"""config: every key the Java reads from a .ini vs every key the shipped .ini files define.

Server behaviour modelled (all of it in java/org/l2jmobius/commons/util/ConfigReader.java):
  - the file is read with java.util.Properties.load (:65): a key is case sensitive, '=' ':' or blank end it, the value keeps trailing blanks;
  - a missing file only logs a warning (:58) and a missing key logs a warning and returns the call's default (getInt :208; the same shape in every getter);
  - a value that does not parse returns the default too (getInt :199-205); Boolean.parseBoolean never fails, it is true only for "true" (getBoolean :115).
Modules: ModuleManager.java:121-122 reads <module>/config/module.ini ("Enabled", default false); module scripts read the rest through context.config() -> ModuleConfig.java (same ConfigReader).
shortcut: getStringPropertyNames (ConnectionConfig.java:85, Network.ini) counts as reading every key of that file; tools/ (Search, DatabaseInstaller) and dist/db_installer, dist/launcher are not modelled, upgrade when one of them reads a key that matters.
"""

import difflib
import re
import sys
from collections import defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from index import line_of, read, strip_comments  # noqa: E402

AREA = "config"
CHECKS = {
    "INI_KEY_MISSING": "Java reads a key its shipped .ini does not define, so the call's default is used (ConfigReader.java:208: 'not found ... using default')",
    "INI_KEY_UNREAD": "a shipped .ini key that no reader of that file asks for: dead or misspelled (ConfigReader only returns keys that are asked for, Properties is case sensitive)",
    "INI_KEY_WRONG_FILE": "Java reads key K from file A, A lacks K, and K sits unread in another shipped .ini (ConfigReader.java:65 loads one file per reader)",
    "INI_DEFAULT_CONFLICT": "one key read with two different literal defaults (ConfigReader.java:208: each call returns its own default)",
    "INI_BAD_VALUE": "ini value that the getter cannot parse, or a boolean that is not true/false (ConfigReader.java:199-205 returns the default; :115 parseBoolean gives false)",
    "INI_FILE_MISSING": "a ConfigReader opens a file that is not shipped (ConfigReader.java:58: warning, every key falls back to its default)",
    "INI_FILE_UNREAD": "a shipped .ini that no ConfigReader opens",
}
REVIEWED = {
    ("INI_DEFAULT_CONFLICT", "modules/living-population/config/module.ini:Enabled"): "module.ini ships Enabled = True, so neither default (ModuleManager.java:122 false, LivingPopulationModule.java:95 true) is ever used",
    ("INI_FILE_UNREAD", "modules/living-population/config/quests.ini"): "read by hand, not ConfigReader: LivingPopulationManager.questsOff parses 'Q<n> = True|False' lines (QUESTS_INI, LivingPopulationManager.java:186,546)",
}

GETTERS = "getBoolean|getByte|getShort|getInt|getLong|getFloat|getDouble|getString|getEnum|getDuration|getIntArray|getValue|containsKey|getStringPropertyNames"
STR = r'"((?:[^"\\]|\\.)*)"'
CALL = re.compile(rf"\b(\w+)\s*\.\s*({GETTERS})\s*\(")
MODCALL = re.compile(r"\b\w+\s*\.\s*config\(\)\s*\.\s*(getBoolean|getInt|getLong|getDouble|getString)\s*\(")
NEW_READER = re.compile(r"\b(?:[\w.]*\.)?ConfigReader\s+(\w+)\s*=\s*new\s+(?:[\w.]*\.)?ConfigReader\s*\(")
ANY_READER = re.compile(r"\b(?:[\w.]*\.)?ConfigReader\s+(\w+)\s*[,)=;]")


def split_args(text, i):
    """Arguments of a call whose '(' is just before index i: (list of arg strings, index after ')')."""
    args, depth, start, n = [], 1, i, len(text)
    while i < n and depth:
        c = text[i]
        if c in "\"'":
            j = i + 1
            while j < n and text[j] != c:
                j += 2 if text[j] == "\\" else 1
            i = j
        elif c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if not depth:
                break
        elif c == "," and depth == 1:
            args.append(text[start:i].strip())
            start = i + 1
        i += 1
    args.append(text[start:i].strip())
    return [a for a in args if a != ""], i + 1


def properties(path):
    """key -> (value, line) as java.util.Properties.load reads it (last duplicate wins, value keeps trailing blanks)."""
    lines, out, i = read(path).replace("\r\n", "\n").split("\n"), {}, 0
    while i < len(lines):
        raw, start = lines[i].lstrip(" \t\f"), i + 1
        i += 1
        if not raw or raw[0] in "#!":
            continue
        while (len(raw) - len(raw.rstrip("\\"))) % 2 and i < len(lines):  # odd trailing backslashes continue the line
            raw = raw[:-1] + lines[i].lstrip(" \t\f")
            i += 1
        m = re.match(r"((?:\\.|[^=:\s\\])*)[ \t\f]*(?:[=:][ \t\f]*|[ \t\f]+)?(.*)$", raw)
        out[m.group(1)] = (m.group(2), start)
    return out


def reads_in_java(java, ini_roots, game):
    """Yield dicts {path, key (literal or None), pattern (regex for a dynamic key), getter, default, file, line} for one core Java file."""
    text = strip_comments(read(java))
    rel = str(java.relative_to(game))
    bindings = []  # (pos, var, path or None)
    for m in ANY_READER.finditer(text):
        bindings.append((m.start(), m.group(1), None))
    for m in NEW_READER.finditer(text):
        args, _ = split_args(text, m.end())
        path = resolve_path(text, args[0], m.start(), game) if args else None
        bindings = [b for b in bindings if not (b[1] == m.group(1) and abs(b[0] - m.start()) < 2)]
        bindings.append((m.start(), m.group(1), path or "?"))
    bindings.sort()
    paths = {b[2] for b in bindings if b[2] not in (None, "?")}
    for m in CALL.finditer(text):
        var, getter = m.group(1), m.group(2)
        prior = [b for b in bindings if b[1] == var and b[0] < m.start()]
        if not prior:
            continue
        path = prior[-1][2]
        if path == "?":
            continue  # shortcut: reader whose file name is built at run time, upgrade when a shipped key hides behind one
        if path is None:
            path = next(iter(paths)) if len(paths) == 1 else None  # a reader handed in as a parameter: the file's only own reader
        args, _ = split_args(text, m.end())
        if getter == "getStringPropertyNames":
            yield {"path": path, "key": None, "pattern": ".+", "getter": getter, "default": None, "file": rel, "line": line_of(text, m.start())}
            continue
        if not args:
            continue
        key_expr = args[0]
        if re.fullmatch(r"\w+", key_expr):  # a key held in a local (SiegeManager.java:146 configKey = castle.getName() + "ControlTower" + i): use its last assignment
            prev = re.findall(r"\b%s\s*=\s*([^;=]+);" % key_expr, text[:m.start()])
            key_expr = prev[-1].strip() if prev else key_expr
        k = key_of(key_expr)
        default = args[-1] if len(args) > 1 and getter not in ("getValue", "containsKey") else None
        yield {"path": path, "key": k[0], "pattern": k[1], "getter": getter, "default": default, "file": rel, "line": line_of(text, m.start())}


def key_of(expr):
    """(literal key, None) for a plain string literal; else (None, regex) from its '+' pieces ('TargetFrame.' + x -> TargetFrame\\..+)."""
    m = re.fullmatch(STR, expr)
    if m:
        return m.group(1), None
    parts, depth, cur = [], 0, ""
    for c in expr:
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        if c == "+" and not depth:
            parts.append(cur)
            cur = ""
        else:
            cur += c
    parts.append(cur)
    rx = "".join(re.escape(p.strip()[1:-1]) if re.fullmatch(STR, p.strip()) else ".+" for p in parts)
    return None, rx


def resolve_path(text, expr, pos, game):
    """Path (relative to the server folder, no './') of a ConfigReader argument: literal, String.format with the base folder, a variable assigned one of those, or a method parameter whose caller passes a literal."""
    expr = expr.strip()
    m = re.fullmatch(rf"String\.format\(\s*{STR}\s*(?:,.*)?\)", expr, re.S)
    if m:  # every caller passes the base folder "config": GameServer/ConfigLoader.java:BASE_CONFIG_PATH, DatabaseFactory.java:67
        return norm(m.group(1).replace("%s", "config"))
    m = re.fullmatch(STR, expr)
    if m:
        return norm(m.group(1))
    if re.fullmatch(r"\w+", expr):
        for a in re.finditer(rf"\b{expr}\s*=\s*([^;]+);", text):
            got = resolve_path(text, a.group(1), pos, game)
            if got:
                return got
        sig = None  # a parameter of the enclosing method: find that method's callers with a literal
        for s in re.finditer(r"\b(\w+)\s*\(([^()]*\bString\s+" + expr + r"\b[^()]*)\)\s*(?:throws [\w, .]+)?\{", text[:pos]):
            sig = s.group(1)
        if sig:
            for f in list(game.joinpath("java").rglob("*.java")) + list(game.joinpath("dist/game/modules").rglob("*.java")):
                t = read(f)
                c = re.search(rf"\b{sig}\(\s*{STR}\s*\)", t)
                if c:
                    return norm(c.group(1))
    return None


def norm(p):
    return re.sub(r"^\./", "", p.replace("\\", "/"))


def literal(expr):
    """Comparable form of a literal default, None when the default is not a plain literal."""
    e = expr.strip()
    if e in ("true", "false"):
        return e
    if re.fullmatch(STR, e):
        return '"' + e[1:-1] + '"'
    m = re.fullmatch(r"([+-]?[\d_]*\.?\d+(?:[eE][+-]?\d+)?)[LlFfDd]?", e)
    if m:
        return repr(float(m.group(1).replace("_", "")))
    return None


def bad_value(getter, value):
    if getter in ("getInt", "getLong", "getShort", "getByte"):
        lo, hi = {"getInt": (-2**31, 2**31 - 1), "getLong": (-2**63, 2**63 - 1), "getShort": (-2**15, 2**15 - 1), "getByte": (-128, 127)}[getter]
        return not (re.fullmatch(r"[+-]?\d+", value) and lo <= int(value) <= hi)  # Integer.parseInt: no blanks, no '1.0'
    if getter in ("getDouble", "getFloat"):
        return not re.fullmatch(r"[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?[fFdD]?|[+-]?(NaN|Infinity)", value.strip())
    if getter == "getBoolean":
        return value.lower() not in ("true", "false")
    return False


def ikey(ix, ini):
    """Path of an ini as the Java names it: relative to the server folder (dist/game or dist/login)."""
    return "/".join(ini.relative_to(ix.dist).parts[1:])


def scan(ix):
    game = ix.game
    reads = []  # {path (relative, 'config/X.ini' or 'modules/<id>/config/module.ini'), roots...}
    for java in sorted(ix.java.rglob("*.java")):
        parts = java.relative_to(ix.java).parts
        if "tools" in parts[:4]:
            continue
        roots = ("login",) if "loginserver" in parts else ("game",) if "gameserver" in parts else ("game", "login")
        for r in reads_in_java(java, roots, game):
            reads.append(dict(r, roots=roots))
    ModuleManager = ix.java / "org/l2jmobius/gameserver/modules/ModuleManager.java"
    mm_text = strip_comments(read(ModuleManager)) if ModuleManager.is_file() else ""
    mm_line = line_of(mm_text, max(0, mm_text.find('"Enabled"')))
    for d in sorted((ix.dist / "game" / "modules").glob("*/")):
        if not (d / "config" / "module.ini").is_file():
            continue
        path = f"modules/{d.name}/config/module.ini"
        reads.append({"path": path, "key": "Enabled", "pattern": None, "getter": "getBoolean", "default": "false", "file": ix.rel(ModuleManager), "line": mm_line, "roots": ("game",)})
        for java in sorted((d / "scripts").rglob("*.java")):
            text = strip_comments(read(java))
            for m in MODCALL.finditer(text):
                args, _ = split_args(text, m.end())
                k = key_of(args[0]) if args else (None, ".+")
                reads.append({"path": path, "key": k[0], "pattern": k[1], "getter": m.group(1), "default": args[-1] if len(args) > 1 else None, "file": ix.rel(java), "line": line_of(text, m.start()), "roots": ("game",)})

    # Resolve each read onto the shipped file(s) it opens.
    by_ini = defaultdict(list)  # Path -> reads
    out = []
    seen_missing = set()
    loose = [re.compile(r["pattern"]) for r in reads if r["path"] is None and r["key"] is None and r["pattern"] != ".+"]  # shortcut: a reader handed in from another class (TargetFramePolicy) only silences dead-key hits, upgrade when a missing key hides behind one
    for r in reads:
        if r["path"] is None:
            continue
        found = [ix.dist / root / r["path"] for root in r["roots"] if (ix.dist / root / r["path"]).is_file()]
        if not found:
            if r["path"] not in seen_missing and not r["path"].startswith("modules/"):
                seen_missing.add(r["path"])
                out.append({"check": "INI_FILE_MISSING", "key": r["path"], "file": r["file"], "line": r["line"], "message": f"reads {r['path']}, which is not shipped (every key falls back to its default)"})
            continue
        for f in found:
            by_ini[f].append(r)

    inis = [p for base in (ix.dist / "game" / "config", ix.dist / "login" / "config", ix.dist / "game" / "modules") for p in sorted(base.rglob("*.ini"))]
    props = {p: properties(p) for p in inis}
    unread, missing = {}, {}  # (ini, key) -> info
    for ini in inis:
        rs = by_ini.get(ini)
        relp = ix.rel(ini)
        inkey = ikey(ix, ini)
        if not rs:
            out.append({"check": "INI_FILE_UNREAD", "key": inkey, "file": relp, "line": 1, "message": "no ConfigReader opens this file"})
            continue
        literal_reads = defaultdict(list)
        patterns = []
        for r in rs:
            if r["key"] is not None:
                literal_reads[r["key"]].append(r)
            else:
                patterns.append(re.compile(r["pattern"]))
        # missing keys
        for key, rr in sorted(literal_reads.items()):
            if key in props[ini] or any(r["getter"] == "containsKey" for r in rr):  # an explicit presence test handles the absence itself (ThreadConfig.java:63)
                continue
            missing[(ini, key)] = rr
        # unread keys
        for key, (value, line) in props[ini].items():
            if key in literal_reads or any(p.fullmatch(key) for p in patterns + loose):
                continue
            unread[(ini, key)] = (value, line, inkey)
        # bad values
        for key, rr in literal_reads.items():
            if key not in props[ini]:
                continue
            value, line = props[ini][key]
            for r in rr:
                if bad_value(r["getter"], value):
                    out.append({"check": "INI_BAD_VALUE", "key": f"{inkey}:{key}", "file": relp, "line": line,
                                "message": f"{key} = {value!r} read by {r['getter']} at {r['file']}:{r['line']} falls back to the default {r['default']}" if r["getter"] != "getBoolean"
                                else f"{key} = {value!r} read as boolean at {r['file']}:{r['line']} is not true/false, so it is false"})
                    break
        # conflicting defaults
        for key, rr in sorted(literal_reads.items()):
            lits = {}
            for r in rr:
                v = literal(r["default"]) if r["default"] else None
                if v is not None:
                    lits.setdefault(v, r)
            if len(lits) > 1:
                sites = "; ".join(f"{r['default']} at {r['file']}:{r['line']}" for r in lits.values())
                first = next(iter(lits.values()))
                out.append({"check": "INI_DEFAULT_CONFLICT", "key": f"{inkey}:{key}", "file": first["file"], "line": first["line"], "message": f"{key} ({inkey}) read with different defaults: {sites}"})

    # Pair the two sides: wrong file / near-miss.
    unread_by_name = defaultdict(list)
    for (ini, key), info in unread.items():
        unread_by_name[key].append((ini, info))
    wrong_missing, wrong_unread = set(), set()
    for (ini, key), rr in sorted(missing.items(), key=lambda kv: (str(kv[0][0]), kv[0][1])):
        r = rr[0]
        elsewhere = [(i, info) for i, info in unread_by_name.get(key, []) if i != ini]
        if elsewhere:
            where = ", ".join(info[2] + ":" + str(info[1]) for _, info in elsewhere)
            wrong_missing.add((ini, key))
            wrong_unread.update((i, key) for i, _ in elsewhere)
            out.append({"check": "INI_KEY_WRONG_FILE", "key": f"{ikey(ix, ini)}:{key}", "file": r["file"], "line": r["line"], "message": f"{key} is read from {ikey(ix, ini)} (default {r['default']}) but only {where} defines it"})
    near = {}
    for (ini, key), rr in missing.items():
        pool = [k for (i, k) in unread if i == ini]
        low = {k.lower(): k for k in pool}
        hit = low.get(key.lower()) or next(iter(difflib.get_close_matches(key, pool, 1, 0.85)), None)
        if hit:
            near[(ini, key)] = hit
    near_back = {(i, v): k for (i, k), v in near.items()}
    for (ini, key), rr in sorted(missing.items(), key=lambda kv: (str(kv[0][0]), kv[0][1])):
        if (ini, key) in wrong_missing:
            continue
        r = rr[0]
        inkey = ikey(ix, ini)
        more = f"; the ini has the near-miss {near[(ini, key)]!r}" if (ini, key) in near else ""
        out.append({"check": "INI_KEY_MISSING", "key": f"{inkey}:{key}", "file": r["file"], "line": r["line"], "message": f"{key} read from {inkey} ({r['getter']}, default {r['default']}) is not in the file{more}"})
    for (ini, key), (value, line, inkey) in sorted(unread.items(), key=lambda kv: (str(kv[0][0]), kv[1][1])):
        if (ini, key) in wrong_unread:
            continue
        more = f"; read but missing there: {near_back[(ini, key)]!r}" if (ini, key) in near_back else ""
        out.append({"check": "INI_KEY_UNREAD", "key": f"{inkey}:{key}", "file": ix.rel(ini), "line": line, "message": f"{key} = {value!r} is read by nothing{more}"})
    return out
