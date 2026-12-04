"""Static quest validator: finds quest script bugs from the Java and html alone (no server, no DB).

Usage: python3 tools/quest_validator.py [game_folder] [--json out.json] [--only CHECK,...] [--all (include REVIEWED)]
game_folder is the folder holding dist/ (default: this script's parent's parent). Exit 1 when anything is found.

Checks (each finding: check, quest, file:line, message):
  MISSING_HTML      a "x.htm(l)" literal in a quest's Java has no file (Quest.getHtm: script folder, then quests/<name>/)
  BYPASS_TARGET     an html link "bypass [-h] Script <Name> ..." names no script class (ScriptManager lookup is case-sensitive)
  BYPASS_EVENT_FILE an html link sends event "x.htm" to a quest that echoes events, and x.htm does not exist
  EVENT_UNHANDLED   an html link sends an event the target quest (or its base class) never names: the click does nothing
  QUIT_NO_HANDLER   a link labelled Quit / I quit / Give up opens a closing page (no further links) no handler names: quest stays active
  MEMO_NEVER_SET    the quest reads memoState but never sets it, so every read is 0
  NO_START_STATE    the quest has a start NPC but never creates a QuestState: nobody can start it
  UNKNOWN_NPC       an add*Id(...) NPC id is in no npcs/*.xml: that registration never fires
  UNKNOWN_ITEM      a quest item id (register/give/reward/count/has) is in no items/*.xml
  BRANCH_NOT_REGISTERED  onTalk/onKill/onFirstTalk has a case for an NPC the quest never registers for that event: dead branch
  TIMER_UNHANDLED   startQuestTimer("X") where onEvent never handles "X": the timer does nothing
  REWARD_MULTIPLIED a registered quest item checked with an exact count (== / !=) is handed out with rewardItems, which applies the
                    quest reward rate, so extra copies break the check (the Trial of the Guildsman class)
  DROP_NAME_MISMATCH onKill gives an item named after another monster group of the same switch (ROAD_RATMAN_HEAD under the
                    LETO_LIZARDMAN cases: the Test of the Champion class). A candidate: read the case before fixing
  PARTY_ITEM_TO_KILLER  onKill picks a party member (getRandomPartyMember/State) but a give/count/take/sound call still names the killer parameter
  KILL_WITHOUT_STARTED  onKill takes getQuestState(x, false) with no party pick and never tests the state or cond: a CREATED state (only talked to
                    the NPC, maybe refused) gets quest drops
  ONE_TIME_EXIT_REPEATABLE  quest id < 200 whose every exitQuest is repeatable (exitQuest(true...) / QuestType.REPEATABLE) and that has a completed
                    branch (getAlreadyCompletedMsg / State.COMPLETED / isCompleted()): a story quest that pays again

Not covered (need a reader): wrong item counts, steps that skip a turn-in, items consumed on start that cannot be re-obtained.
"""

import json
import re
import sys
from pathlib import Path

HTML_LIT = re.compile(r'"((?:data/)?[\w\-/]+\.html?)"')
BYPASS = re.compile(r'<a\s[^>]*action\s*=\s*"bypass(?:\s+-h)?\s+Script\s+([^"\s]+)(?:\s+([^"]*))?"[^>]*>(.*?)</a>', re.I | re.S)
QUIT_LABEL = re.compile(r"(i\s+)?(want to\s+|will\s+)?(quit|abandon|give up)\b", re.I)
CHECKS = ("MISSING_HTML", "BYPASS_TARGET", "BYPASS_EVENT_FILE", "EVENT_UNHANDLED", "QUIT_NO_HANDLER", "MEMO_NEVER_SET", "NO_START_STATE", "UNKNOWN_NPC", "UNKNOWN_ITEM", "BRANCH_NOT_REGISTERED", "TIMER_UNHANDLED", "REWARD_MULTIPLIED", "DROP_NAME_MISMATCH", "PARTY_ITEM_TO_KILLER", "KILL_WITHOUT_STARTED", "ONE_TIME_EXIT_REPEATABLE")
GENERIC = {"HEAD", "FANG", "SKIN", "BONE", "CLAW", "TOOTH", "BLOOD", "HEART", "WING", "FEATHER", "SCALE", "PIECE", "FRAGMENT", "SHARD", "TOTEM", "BEAD", "EGG", "TAIL", "HIDE", "LEATHER", "ELITE", "LEADER", "SOLDIER", "WARRIOR", "ARCHER", "SHAMAN", "WIZARD", "SCOUT", "GUARD", "KNIGHT", "QUEEN", "KING", "GIANT", "ORDER", "LETTER", "BOOK", "PAGE", "NOTE", "LIST", "MARK", "SEAL", "PROOF", "TOKEN", "BADGE", "STONE", "CRYSTAL", "SPORE", "DUST", "POWDER", "ESSENCE", "SOUL", "SPIRIT", "LORD", "MASTER", "GREAT", "LESSER", "GREATER", "YOUNG", "ELDER", "WILD", "DARK", "GIANT", "QUEST", "ITEM", "ADENA"}
# Findings read by hand and found correct: (check, quest, file name) -> why. Printed only with --all.
REVIEWED = {
    ("QUIT_NO_HANDLER", "Q00327_RecoverTheFarmland", "30314-02.htm"): "Quit leaves Nestle's relic trade menu, not the quest",
    ("QUIT_NO_HANDLER", "Q00327_RecoverTheFarmland", "30314-08.htm"): "Quit leaves Nestle's relic trade menu, not the quest",
    ("QUIT_NO_HANDLER", "Q00343_UnderTheShadowOfTheIvoryTower", "30935-01.htm"): "Quit leaves Trumpin's coin-toss game",
    ("QUIT_NO_HANDLER", "Q00343_UnderTheShadowOfTheIvoryTower", "30935-06.htm"): "Quit leaves Trumpin's coin-toss game",
    ("QUIT_NO_HANDLER", "Q00343_UnderTheShadowOfTheIvoryTower", "30935-07.htm"): "Quit leaves Trumpin's coin-toss game",
    ("QUIT_NO_HANDLER", "Q00345_MethodToRaiseTheDead", "30912-02.htm"): "Quit declines buying the powder",
    ("QUIT_NO_HANDLER", "Q00501_ProofOfClanAlliance", "30757-01.htm"): "Quit declines the Statue of Offering test",
    ("DROP_NAME_MISMATCH", "Q00275_DarkWingedSpies", "Q00275_DarkWingedSpies.java"): "bats carry the Varangka parasite and the tracker pays fangs: retail",
    ("DROP_NAME_MISMATCH", "Q00416_PathOfTheOrcShaman", "Q00416_PathOfTheOrcShaman.java"): "spiders carry Durka parasites that summon the Durka spirit: retail",
}
REGISTER = {"addStartNpc": "talk", "addTalkId": "talk", "addFirstTalkId": "firsttalk", "addKillId": "kill", "addAttackId": "attack", "addSpawnId": "spawn", "addSkillSeeId": "skillsee", "addAggroRangeEnterId": "aggro"}
HANDLER_EVENT = {"onTalk": "talk", "onKill": "kill", "onFirstTalk": "firsttalk"}


def strip_comments(src):
    """Java source with comments blanked (line count kept), so commented-out code never counts."""
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if c == '"':
            j = i + 1
            while j < n and src[j] not in '"\n':
                j += 2 if src[j] == "\\" else 1
            out.append(src[i:j + 1])
            i = j + 1
        elif src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append("\n" * src.count("\n", i, j))
            i = j
        else:
            out.append(c)
            i += 1
    return "".join(out)


def line_of(text, pos):
    return text.count("\n", 0, pos) + 1


def calls(src, name):
    """(start offset, top-level argument strings) for every call name(...)."""
    for m in re.finditer(rf"\b{name}\s*\(", src):
        depth, i, start, args = 1, m.end(), m.end(), []
        while i < len(src) and depth:
            c = src[i]
            if c in "([{":
                depth += 1
            elif c in ")]}":
                depth -= 1
            elif c == "," and depth == 1:
                args.append(src[start:i].strip())
                start = i + 1
            elif c == '"':
                i = src.index('"', i + 1) if '"' in src[i + 1:i + 200] else i
            i += 1
        args.append(src[start:i - 1].strip())
        yield m.start(), [a for a in args if a]


def body(src, method):
    """Text of the first method named method(...) {...}, else ""."""
    m = re.search(rf"\b(?:public|protected)\s+\w+\s+{method}\s*\([^)]*\)\s*\{{", src)
    if not m:
        return ""
    depth, i = 1, m.end()
    while i < len(src) and depth:
        depth += {"{": 1, "}": -1}.get(src[i], 0)
        i += 1
    return src[m.end():i]


def constants(src):
    ints = {k: int(v) for k, v in re.findall(r"\bfinal\s+int\s+(\w+)\s*=\s*(-?\d+)\s*;", src)}
    arrays = {}
    for k, v in re.findall(r"\bfinal\s+int\s*\[\]\s*(\w+)\s*=\s*(?:new\s+int\s*\[\]\s*)?\{([^}]*)\}", src):
        arrays[k] = [t.strip() for t in v.split(",") if t.strip()]
    return ints, arrays


def read(path):
    return path.read_text(encoding="utf-8", errors="replace")


class Quest:
    def __init__(self, java, game, classes):
        self.java, self.name, self.folder, self.game = java, java.stem, java.parent, game
        self.src = strip_comments(read(java))
        ext = re.search(r"\bclass\s+\w+\s+extends\s+(\w+)", self.src)
        base = classes.get(ext.group(1)) if ext and ext.group(1) not in ("Quest", "Script") else None
        ev = self.src + (strip_comments(read(base)) if base else "")  # a base class (AbstractSagaQuest) may handle the events
        self.literals = set(re.findall(r'"((?:[^"\\\n]|\\.)*)"', ev))
        self.echoes = bool(re.search(r"\bhtmltext\s*=\s*event\s*;|\breturn\s+event\s*;", ev))
        self.parses_int = bool(re.search(r"Integer\.parseInt\(\s*event", ev))
        self.prefixes = set(re.findall(r'event\.(?:startsWith|contains)\(\s*"([^"]+)"', ev))
        self.splits = bool(re.search(r"event\.(?:substring|split|indexOf)\(|new StringTokenizer\(\s*event", ev))
        self.ints, self.arrays = constants(ev)
        self.handled = set(re.findall(r'case\s+"([^"]+)"\s*:', ev)) | set(re.findall(r'event\.equals(?:IgnoreCase)?\(\s*"([^"]+)"\s*\)', ev)) | set(re.findall(r'"([^"]+)"\.equals(?:IgnoreCase)?\(\s*event\s*\)', ev))

    def resolve(self, expr):
        """Ids an argument stands for: an int literal, an int constant, or an int[] constant; None when it cannot be read."""
        expr = expr.strip()
        if re.fullmatch(r"\d+", expr):
            return [int(expr)]
        if expr in self.ints:
            return [self.ints[expr]]
        if expr in self.arrays:
            out = []
            for t in self.arrays[expr]:
                r = self.resolve(t)
                if r is None:
                    return None
                out += r
            return out
        return None

    def html_exists(self, name):
        if name.startswith("data/"):
            return (self.game / "dist/game" / name).is_file()
        return (self.folder / name).is_file() or (self.game / "dist/game/data/scripts/quests" / self.name / name).is_file()

    def names_event(self, event):
        head = event.split()[0]
        if event in self.literals or head in self.literals or any(event.startswith(p) for p in self.prefixes):
            return True
        if self.parses_int and re.fullmatch(r"-?\d+", head):
            return True
        return self.splits and " " in event  # "cmd arg" events taken apart in code: trust them


def scan(game, only=None, show_reviewed=False):
    scripts = game / "dist/game/data/scripts"
    findings = []

    def add(check, quest, path, line, msg):
        if (not only or check in only) and (show_reviewed or (check, quest, path.name) not in REVIEWED):
            f = {"check": check, "quest": quest, "file": str(path.relative_to(game)), "line": line, "message": msg}
            if f not in findings:
                findings.append(f)

    classes = {p.stem: p for p in scripts.rglob("*.java")}
    lower = {k.lower(): k for k in classes}
    npc_ids = {int(i) for f in (game / "dist/game/data/stats/npcs").rglob("*.xml") for i in re.findall(r'<npc\s+id="(\d+)"', read(f))}
    item_ids = {int(i) for f in (game / "dist/game/data/stats/items").rglob("*.xml") for i in re.findall(r'<item\s+id="(\d+)"', read(f))}
    quests = {j.stem: Quest(j, game, classes) for j in sorted((scripts / "quests").glob("Q*/*.java")) if j.stem == j.parent.name}

    for q in quests.values():
        src = q.src
        seen = set()
        for m in HTML_LIT.finditer(src):
            name = m.group(1)
            if name in seen or not name[0].isalnum() or q.html_exists(name):
                continue  # "-01.htm" style fragments are built names
            if src[m.end():m.end() + 3].lstrip().startswith("+") or src[max(0, m.start() - 3):m.start()].rstrip().endswith("+"):
                continue
            seen.add(name)
            if re.match(r"\s*:", src[m.end():]) and src[:m.start()].rstrip().endswith("case"):
                continue  # an event name the handler answers itself; links to it are checked from the html side
            kind = "returned/shown"
            add("MISSING_HTML", q.name, q.java, line_of(src, m.start()), f'"{name}" ({kind}) has no file in {q.folder.name}/')
        for get, setter in (("MemoState", "setMemoState"), ("MemoStateEx", "setMemoStateEx")):
            m = re.search(rf"\b(get|is){get}\s*\(", src)
            if m and not re.search(rf"\b{setter}\s*\(", src):
                add("MEMO_NEVER_SET", q.name, q.java, line_of(src, m.start()), f"reads {get[0].lower() + get[1:]} but never calls {setter}: every read is 0")
        if re.search(r"\baddStartNpc\s*\(", src) and not (re.search(r"getQuestState\s*\([^;]*?,\s*(?!false\s*\))[^;]*?\)", src) or re.search(r"\bnewQuestState\s*\(", src)):
            add("NO_START_STATE", q.name, q.java, line_of(src, re.search(r"\baddStartNpc\s*\(", src).start()), "has a start NPC but never creates a QuestState (no getQuestState(player, true)): nobody can start it")

        registered = {}
        for meth, kind in REGISTER.items():
            for pos, args in calls(src, meth):
                for a in args:
                    ids = q.resolve(a)
                    for i in ids or []:
                        registered.setdefault(kind, set()).add(i)
                        if npc_ids and i not in npc_ids:
                            add("UNKNOWN_NPC", q.name, q.java, line_of(src, pos), f"{meth}({a}) = {i}: no NPC with that id in npcs/*.xml")
        for meth, first in (("registerQuestItems", 0), ("giveItems", 1), ("rewardItems", 1), ("giveItemRandomly", None), ("getQuestItemsCount", 1), ("hasQuestItems", 1), ("hasAtLeastOneQuestItem", 1)):
            for pos, args in calls(src, meth):
                if meth == "giveItemRandomly":
                    picked = [args[2]] if len(args) >= 7 else [args[1]] if len(args) >= 2 else []
                else:
                    picked = args[first:first + 1] if meth in ("giveItems", "rewardItems") else args[first:]
                for a in picked:
                    for i in q.resolve(a) or []:
                        if item_ids and i > 0 and i not in item_ids:
                            add("UNKNOWN_ITEM", q.name, q.java, line_of(src, pos), f"{meth}(... {a} ...) = item {i}: no item with that id in items/*.xml")
        quest_items = set()
        for _, args in calls(src, "registerQuestItems"):
            for a in args:
                quest_items |= set(q.resolve(a) or [])
        exact = set(re.findall(r"getQuestItemsCount\(\s*\w+(?:\.getPlayer\(\))?\s*,\s*(\w+)\s*\)\s*[!=]=", src))
        for pos, args in calls(src, "rewardItems"):
            if len(args) >= 2 and args[1] in exact:
                for i in q.resolve(args[1]) or []:
                    if i in quest_items:
                        add("REWARD_MULTIPLIED", q.name, q.java, line_of(src, pos), f"rewardItems({args[1]}) hands out a registered quest item: the quest reward rate multiplies it (use giveItems)")
        for meth, kind in HANDLER_EVENT.items():
            b = body(src, meth)
            if not b or kind not in registered and kind != "talk":
                continue
            regs = registered.get(kind, set()) | (registered.get("talk", set()) if kind == "firsttalk" else set())
            for sw in re.finditer(r"switch\s*\(\s*(?:npc\.getId\(\)|npcId)\s*\)\s*\{", b):
                depth, i = 1, sw.end()
                while i < len(b) and depth:
                    depth += {"{": 1, "}": -1}.get(b[i], 0)
                    i += 1
                block = b[sw.end():i]
                # only this switch's own labels: those at brace depth 0 of its block (nested switches sit deeper)
                labels, d = [], 0
                for tok in re.finditer(r"[{}]|\bcase\s+(\w+)\s*:", block):
                    if tok.group(0) == "{":
                        d += 1
                    elif tok.group(0) == "}":
                        d -= 1
                    elif d == 0:
                        labels.append(tok.group(1))
                for lab in labels:
                    for i2 in q.resolve(lab) or []:
                        if regs and i2 not in regs:
                            add("BRANCH_NOT_REGISTERED", q.name, q.java, line_of(src, src.find(b) + sw.start()), f"{meth} has case {lab} ({i2}) but the quest never registers that NPC for {kind}: the branch never runs")
        kb = body(src, "onKill")
        for sw in re.finditer(r"switch\s*\(\s*(?:npc\.getId\(\)|npcId)\s*\)\s*\{", kb):
            groups, labels, start, d, i = [], [], None, 0, sw.end()
            while i < len(kb):
                c = kb[i]
                lab = re.match(r"(case\s+(\w+)\s*:|default\s*:)", kb[i:]) if d == 0 else None
                if lab:
                    if start is not None and labels and kb[start:i].strip():
                        groups.append((labels, kb[start:i], start))
                        labels = []
                    labels.append(lab.group(2) or "default")
                    i += lab.end()
                    start = i
                    continue
                if c == "{":
                    d += 1
                elif c == "}":
                    d -= 1
                    if d < 0:
                        break
                i += 1
            if start is not None and labels:
                groups.append((labels, kb[start:i], start))
            toks = lambda names: {t for n in names for t in n.split("_") if len(t) >= 4 and t not in GENERIC}
            for gi, (labs, gbody, gpos) in enumerate(groups):
                own = toks(labs)
                other = toks(l for gj, (ls, _, _) in enumerate(groups) if gj != gi for l in ls) - own
                for meth in ("giveItems", "giveItemRandomly", "rewardItems"):
                    for _, args in calls(gbody, meth):
                        item = args[2] if meth == "giveItemRandomly" and len(args) >= 7 else args[1] if len(args) > 1 else ""
                        it = toks([item]) if re.fullmatch(r"[A-Z][A-Z0-9_]+", item) else set()
                        if it and own and not (it & own) and (it & other):
                            add("DROP_NAME_MISMATCH", q.name, q.java, line_of(src, src.find(kb) + gpos), f"cases {', '.join(labs)} give {item}, named after another group's monsters ({', '.join(sorted(it & other))})")
        pm = re.search(r"\bonKill\s*\(\s*Npc\s+\w+\s*,\s*Player\s+(\w+)", src)
        if kb.strip() and pm:
            killer = pm.group(1)
            if re.search(r"\bgetRandomPartyMember(?:State)?\s*\(", kb):
                for meth in ("giveItems", "giveItemRandomly", "rewardItems", "getQuestItemsCount", "hasQuestItems", "takeItems", "playSound"):
                    for pos, args in calls(kb, meth):
                        if args and args[0] == killer:
                            add("PARTY_ITEM_TO_KILLER", q.name, q.java, line_of(src, src.find(kb) + pos), f"onKill picks a party member but {meth}({killer}, ...) goes to the killer")
            elif re.search(r"\bgetQuestState\s*\([^;]*?,\s*false\s*\)", kb) and not re.search(r"\b(?:isStarted|isCond|getCond|getState|isMemoState|getMemoState|isCreated)\s*\(", kb):
                add("KILL_WITHOUT_STARTED", q.name, q.java, line_of(src, src.find(kb)), "onKill never tests that the quest is started: a CREATED state (only talked to the NPC) gets the drops")
        qid = re.match(r"Q0*(\d+)_", q.name)
        exits = [a for _, a in calls(src, "exitQuest")]
        if qid and int(qid.group(1)) < 200 and exits and re.search(r"getAlreadyCompletedMsg|State\.COMPLETED|isCompleted\(\)", src):
            if all(a and (a[0] == "true" or "REPEATABLE" in a[0]) for a in exits):
                add("ONE_TIME_EXIT_REPEATABLE", q.name, q.java, line_of(src, src.find("exitQuest")), "story quest (id < 200) exits only as repeatable: it can be done again")
        for pos, args in calls(src, "startQuestTimer"):
            if args and re.fullmatch(r'"[^"]+"', args[0]):
                name = args[0][1:-1]
                if name not in q.handled and not any(name.startswith(p) for p in q.prefixes) and not q.echoes:
                    add("TIMER_UNHANDLED", q.name, q.java, line_of(src, pos), f'startQuestTimer("{name}") but onEvent never handles "{name}": the timer does nothing')

    for htm in sorted(list(scripts.rglob("*.htm")) + list(scripts.rglob("*.html"))):  # data/html/default holds dead pages (later-chronicle NPCs, pages scripts replaced): left out
        text = read(htm)
        for m in BYPASS.finditer(text):
            target, event, label = m.group(1), (m.group(2) or "").strip(), re.sub(r"<[^>]+>", "", m.group(3)).strip()
            line = line_of(text, m.start())
            if target not in classes:
                hint = lower.get(target.lower())
                add("BYPASS_TARGET", target, htm, line, f'link targets script "{target}" which does not exist' + (f" (case differs from {hint})" if hint else ""))
                continue
            q = quests.get(target)
            if q is None or not event:
                continue
            ev = event.split()[0]
            is_html = bool(re.fullmatch(r"[\w\-]+\.html?", ev))
            if is_html and q.echoes and not q.names_event(event):
                if not q.html_exists(ev):
                    add("BYPASS_EVENT_FILE", q.name, htm, line, f'event "{ev}" is echoed as a page but the file does not exist')
                elif QUIT_LABEL.match(label.strip("\"' ")) and not BYPASS.search(read(q.folder / ev) if (q.folder / ev).is_file() else "x"):
                    add("QUIT_NO_HANDLER", q.name, htm, line, f'"{label}" opens "{ev}", a closing page no handler names: the quest is not ended')
            elif not q.names_event(event) and not (is_html and q.echoes):
                add("EVENT_UNHANDLED", q.name, htm, line, f'event "{event}" is never named in {q.name}.java: the click does nothing')
    return findings


def main(argv):
    game, out_json, only, show_reviewed = Path(__file__).resolve().parent.parent, None, None, False
    args = list(argv)
    while args:
        a = args.pop(0)
        if a == "--json":
            out_json = args.pop(0)
        elif a == "--all":
            show_reviewed = True
        elif a == "--only":
            only = set(args.pop(0).split(","))
        else:
            game = Path(a)
    findings = sorted(scan(game, only, show_reviewed), key=lambda f: (CHECKS.index(f["check"]), f["file"], f["line"]))
    for f in findings:
        print(f'{f["check"]:<18} {f["file"]}:{f["line"]}  {f["message"]}')
    print(", ".join(f'{k} {sum(f["check"] == k for f in findings)}' for k in CHECKS), file=sys.stderr)
    if out_json:
        Path(out_json).write_text(json.dumps(findings, indent=1))
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
