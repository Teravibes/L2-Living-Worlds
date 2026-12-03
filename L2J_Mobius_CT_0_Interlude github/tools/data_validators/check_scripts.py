"""Scripts area: every script under dist/game/data/scripts except quests/ (tools/quest_validator.py) and handlers/.

Reuses quest_validator's Java helpers (calls, Quest) by importing it. Python stdlib only.
How the server resolves what these checks read:
  Script events:  html link "bypass [-h] Script <Name> <event>" -> handlers/bypass/npc/ScriptLink.java:onCommand -> Player.processScriptEvent
                  (Player.java:1455) -> ScriptManager.getScript(<Name>) (class simple name, case sensitive) -> Quest.notifyEvent -> onEvent(event,..).
                  A timer fires the same way: QuestTimer.java:161 -> Quest.notifyEvent(timer name).
  Html names:     Quest.showResult (Quest.java:1233) shows a returned "x.htm(l)" through Quest.getHtm (Quest.java:2342): "data/..." as is, else
                  data/scripts/<package path>/<name>, else data/scripts/quests/<ClassName>/<name>. HtmCache keys are paths under dist/game (HtmCache.java:139).
  Bypass cache:   HtmlUtil.buildHtmlBypassCache (HtmlUtil.java:163) caches the text after the FIRST "-h " of every ="bypass ..." link.
"""

import importlib.util
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from index import line_of, read, strip_comments  # noqa: E402

AREA = "scripts"
SKIP_DIRS = ("quests", "handlers")  # quests: tools/quest_validator.py; handlers: loaded by MasterHandler, not Script classes

CHECKS = {
    "MISSING_HTML": 'a "x.htm(l)" literal (or CONST + "x.htm") the script returns/shows has no file where Quest.getHtm looks (Quest.java:2342); a missing page shows nothing (showHtmlFile, Quest.java:2306) or "My Text is missing" (AbstractHtmlPacket.java:93)',
    "NPC_PAGE_MISSING": 'npc.getId() + "-NN.htm" (or id + "_" ... += "x.html") is returned but no registered NPC has a file <id><suffix> (Quest.getHtm, Quest.java:2342)',
    "LINK_TARGET": 'html link "bypass Script <Name>" names no script class: ScriptManager.getScript(<Name>) is null, Player.processScriptEvent (Player.java:1457) returns silently (pages under scripts/ are covered by quest_validator)',
    "LINK_EVENT_UNHANDLED": 'html link sends an event the target script (or its base class) never names: onEvent returns null, the click does nothing (Player.java:1455, Quest.java:681, Quest.java:921)',
    "LINK_EVENT_FILE": 'html link sends "x.htm" to a script that echoes events (return event) and x.htm has no file (Quest.getHtm, Quest.java:2342)',
    "LINK_DOUBLE_H": 'link "bypass -h bypass -h Script ...": the server caches the text after the first "-h " (HtmlUtil.java:178-183), i.e. "bypass -h Script ...", whose first word is no bypass handler (BypassHandler.getHandler, RequestBypassToServer.java:239): the click never runs',
    "TIMER_UNHANDLED": 'startQuestTimer("X") where onEvent never handles "X": the timer fires Quest.notifyEvent (QuestTimer.java:161) and nothing happens',
    "UNKNOWN_NPC": 'add*Id / addSpawn / NpcData.getTemplate names an NPC id in no stats/npcs file: the listener never fires (Quest.java:2731 logs it; registerConsumer ListenerRegisterType.NPC keys on the id) and addSpawn returns null (Quest.java:4096)',
    "UNKNOWN_ITEM": 'an item id passed to giveItems/takeItems/hasQuestItems/getQuestItemsCount/registerQuestItems/getInventoryItemCount/destroyItemByItemId/addItem/ItemHolder/ItemData.getTemplate is in no stats/items file: giveItems then gives nothing (Quest.java:4786), registerQuestItems logs it (Quest.java:2376)',
    "UNKNOWN_DOOR": 'DoorData.getInstance().getDoor(id) with an id in no Doors.xml door: getDoor returns null (DoorData.java:132, loaded from data/Doors.xml only, DoorData.java:60) and the next call throws',
    "UNKNOWN_ZONE": 'ZoneManager getZoneById/getZoneByName/addEnterZoneId/addExitZoneId names a zone that is in no data/zones file, or by-id with a Class that is not the zone type (ZoneManager.java:567-636, loaded from data/zones, ZoneManager.java:480)',
    "UNKNOWN_SKILL": 'SkillData.getSkill / new SkillHolder with a skill id or level that does not exist: getSkill logs and returns null (SkillData.java:264-283)',
}

# Hits read by hand and found correct: (check, key) -> reason.
_NO_NPC = "NPC id is in no stats/npcs file, so nobody can show this page"
REVIEWED = {
    ("LINK_TARGET", "html/default/30627-1.htm:225_TestOfSearcher"): "unreachable: 30627.htm only has the Quest link, nothing links Chat 1",
    ("LINK_TARGET", "html/default/30628-1.htm:225_TestOfSearcher"): "unreachable: 30628.htm only has the Quest link, nothing links Chat 1",
    ("LINK_TARGET", "html/guard/30348-1.htm:0"): "unreachable: 30348.htm has no Chat 1 link",
    ("LINK_TARGET", "html/default/32029.htm:IceFairySirra"): "spawned NPC 32029 is answered by FreyasSteward.onFirstTalk with its own 32029.html; this default page is never shown",
    **{("LINK_TARGET", f"html/default/{n}.htm:{t}"): _NO_NPC for n, t in (
        (32739, "SeedOfAnnihilation"), (32745, "TowerOfInfinitum"), (32746, "TowerOfInfinitum"), (32747, "TowerOfInfinitum"), (32748, "TowerOfInfinitum"),
        (32748, "DemonPrinceFloor"), (32749, "TowerOfInfinitum"), (32750, "TowerOfInfinitum"), (32751, "TowerOfInfinitum"), (32752, "TowerOfInfinitum"),
        (32752, "RankuFloor"), (32753, "TullyWorkshop"), (32754, "TullyWorkshop"), (32755, "TullyWorkshop"), (32756, "TullyWorkshop"), (32792, "SSQMonasteryOfSilence"))},
    **{("LINK_EVENT_UNHANDLED", f"scripts/ai/others/ClassMaster/test_server_helper{n}.html:ClassMaster:ask=-20&reply={r}"): "page unreferenced: no code or page names test_server_helper033-037"
       for n, r in (("033", 2), ("033", 3), ("033", 4), ("033", 5), ("034", 12), ("035", 13), ("036", 14), ("037", 15))},
    ("LINK_EVENT_UNHANDLED", "scripts/custom/events/Wedding/Instructions.html:Wedding:start"): "page unreferenced: its text was merged into Start.html",
    **{("MISSING_HTML", f"ai/areas/FrozenLabyrinth/Rafforty/Rafforty.java:32020-0{n}.html"): "Freya-era leftover: only a link in a page can send these events and 32020.html has none" for n in (1, 2, 4, 5, 7, 8)},
    **{("UNKNOWN_ITEM", f"ai/areas/FrozenLabyrinth/Rafforty/Rafforty.java:{m}:{i}"): "same dead Rafforty event branches" for m, i in (("giveItems", 16026), ("hasQuestItems", 16025), ("hasQuestItems", 16027), ("takeItems", 16025), ("takeItems", 16027))},
    ("UNKNOWN_ITEM", 'ai/areas/BeastFarm/Tunatun/Tunatun.java:hasQuestItems:15473'): "Tunatun spawns nowhere (dead Gracia script)",
    ("UNKNOWN_ITEM", 'ai/areas/BeastFarm/Tunatun/Tunatun.java:giveItems:15473'): "Tunatun spawns nowhere (dead Gracia script)",
    ("UNKNOWN_ITEM", 'ai/others/CastleCourtMagician/CastleCourtMagician.java:getQuestItemsCount:9912'): "later-chronicle item; CastleWarehouse warehouse-04 is linked from no page, CastleCourtMagician epaulette exchange likewise, so unreachable (do not add the items)",
    ("UNKNOWN_ITEM", 'ai/others/CastleCourtMagician/CastleCourtMagician.java:takeItems:9912'): "later-chronicle item; CastleWarehouse warehouse-04 is linked from no page, CastleCourtMagician epaulette exchange likewise, so unreachable (do not add the items)",
    ("UNKNOWN_ITEM", 'ai/others/CastleWarehouse/CastleWarehouse.java:giveItems:9911'): "later-chronicle item; CastleWarehouse warehouse-04 is linked from no page, CastleCourtMagician epaulette exchange likewise, so unreachable (do not add the items)",
    ("UNKNOWN_ITEM", 'ai/others/CastleWarehouse/CastleWarehouse.java:hasQuestItems:9911'): "later-chronicle item; CastleWarehouse warehouse-04 is linked from no page, CastleCourtMagician epaulette exchange likewise, so unreachable (do not add the items)",
    ("UNKNOWN_ITEM", 'ai/others/CastleWarehouse/CastleWarehouse.java:takeItems:9911'): "later-chronicle item; CastleWarehouse warehouse-04 is linked from no page, CastleCourtMagician epaulette exchange likewise, so unreachable (do not add the items)",
    ("UNKNOWN_ITEM", 'ai/others/CastleWarehouse/CastleWarehouse.java:giveItems:9910'): "later-chronicle item; CastleWarehouse warehouse-04 is linked from no page, CastleCourtMagician epaulette exchange likewise, so unreachable (do not add the items)",
}

NPC_REG = ("addStartNpc", "addTalkId", "addFirstTalkId", "addKillId", "addAttackId", "addSpawnId", "addSkillSeeId", "addSpellFinishedId", "addAggroRangeEnterId",
           "addCreatureSeeId", "addTeleportId", "addAcquireSkillId", "addTrapActionId", "addFactionCallId", "addEventReceivedId", "addMoveFinishedId",
           "addNodeArrivedId", "addRouteFinishedId", "addNpcHateId", "addSummonSpawnId", "addSummonTalkId")
TALK_REG = ("addStartNpc", "addTalkId", "addFirstTalkId")
ZONE_REG = ("addEnterZoneId", "addExitZoneId")
# item call -> which argument slice holds item ids (signatures: Quest.java:4637 rewardItems, :4779 giveItems, :4934/:5032 takeItems, :4383-4523 count/has,
# ItemContainer.java:95/183/485/262 getItemByItemId/getInventoryItemCount/destroyItemByItemId/addItem, Player.java:3425 addItem)
ITEM_CALLS = {"giveItems": (1, 2), "rewardItems": (1, 2), "hasQuestItems": (1, None), "hasAtLeastOneQuestItem": (1, None), "getQuestItemsCount": (1, None),
              "registerQuestItems": (0, None), "getInventoryItemCount": (0, 1), "getItemByItemId": (0, 1), "destroyItemByItemId": (1, 2), "addItem": (1, 2)}
HTML_LIT = re.compile(r'"((?:data/)?[\w\-./]*\.html?)"')
ID_EXPR = r"(?:npc\.getId\(\)|npcId|npc\.getTemplate\(\)\.getId\(\))"
LINK = re.compile(r'action\s*=\s*"(bypass(?:\s+-h)?\s+(?:bypass\s+-h\s+)?)Script\s+([^"\s]+)(?:\s+([^"]*))?"', re.I)
STR_CONST = re.compile(r'\bstatic\s+final\s+String\s+(\w+)\s*=\s*"((?:[^"\\\n]|\\.)*)"\s*;')
INT_CONST = re.compile(r"\bstatic\s+final\s+int\s+(\w+)\s*=\s*(-?\d+)\s*;")
INT_ARRAY = re.compile(r"\bstatic\s+(?:final\s+)?int\s*\[\]\s*(\w+)\s*=\s*(?:new\s+int\s*\[\]\s*)?\{([^}]*)\}")


def receiver(src, pos, cls):
    """True when the call at pos is `<cls>.getInstance().`, whitespace and line breaks allowed between the parts."""
    return re.search(r"\b%s\s*\.\s*getInstance\s*\(\s*\)\s*\.\s*$" % cls, src[max(0, pos - 200):pos]) is not None


def _load_qv(game):
    spec = importlib.util.spec_from_file_location("quest_validator", Path(game) / "tools" / "quest_validator.py")
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


class Script:
    """One script file: its source, package folder, constants and the quest_validator view of it."""

    def __init__(self, qv, ix, java, classes):
        self.java, self.name = java, java.stem
        self.rel = str(java.relative_to(ix.scripts)).replace("\\", "/")
        self.src = strip_comments(read(java))
        pkg = re.search(r"^\s*package\s+([\w.]+)\s*;", self.src, re.M)
        self.pkg = pkg.group(1).replace(".", "/") if pkg else str(java.parent.relative_to(ix.scripts)).replace("\\", "/")
        self.q = qv.Quest(java, ix.game, classes)
        ext = re.search(r"\bclass\s+\w+\s+extends\s+(\w+)", self.src)
        base = classes.get(ext.group(1)) if ext else None
        both = self.src + (strip_comments(read(base)) if base else "")
        self.is_script = (bool(ext) and ext.group(1) in ("Script", "Quest", "Event", "LongTimeEvent", "ClanHallSiegeEngine")) or bool(base and re.search(r"\bextends\s+(Script|Quest)\b", both))
        self.strs = dict(STR_CONST.findall(both))
        self.q.ints = {k: int(v) for k, v in INT_CONST.findall(both)}
        self.q.arrays = {k: [t.strip() for t in v.split(",") if t.strip()] for k, v in INT_ARRAY.findall(both)}
        self.src_all = both
        # event names the script handles: case labels and equals() with a literal or a String constant
        names = set(self.q.handled)
        for lab in re.findall(r"\bcase\s+(\w+)\s*:", both):
            if lab in self.strs:
                names.add(self.strs[lab])
        for ident in re.findall(r"\bevent\.equals(?:IgnoreCase)?\(\s*(\w+)\s*\)|\b(\w+)\.equals(?:IgnoreCase)?\(\s*event\s*\)", both):
            for i in ident:
                if i in self.strs:
                    names.add(self.strs[i])
        self.handled = names
        # onEvent that never reads its event parameter answers every event (EilhalderVonHellmann): nothing can be "unhandled"
        sig = re.search(r"\bonEvent\s*\(\s*String\s+(\w+)", both)
        body = re.sub(r"super\.onEvent\([^)]*\)", "", qv.body(both, "onEvent"))
        self.event_ignored = bool(sig and body and not re.search(rf"\b{sig.group(1)}\b", body))
        self.ci = {n.lower() for n in re.findall(r'\.equalsIgnoreCase\(\s*"([^"]+)"\s*\)', both)}  # compared ignoring case
        # event == <npc id> + "-02.html" (CastleBlacksmith): any registered id followed by that suffix
        self.id_suffixes = set(re.findall(rf'\bevent\.equals(?:IgnoreCase)?\(\s*{ID_EXPR}\s*\+\s*"([^"]+)"\s*\)', both)) | set(re.findall(rf'{ID_EXPR}\s*\+\s*"([^"]+)"\s*\)\s*\.equals(?:IgnoreCase)?\(\s*event\s*\)', both))

    def names_event(self, event):
        head = event.split()[0]
        return self.event_ignored or self.q.names_event(event) or event in self.handled or head in self.handled or head.lower() in self.ci or any(re.fullmatch(r"\d+" + re.escape(x), head) for x in self.id_suffixes)

    def ids(self, expr):
        """Ids an argument stands for: literal, int constant, int[] constant, or MAP.keySet() of a map filled by MAP.put(<id>, ...); None when unreadable."""
        expr = expr.strip()
        m = re.fullmatch(r"(\w+)\.keySet\(\)", expr)
        if m:
            puts = re.findall(rf"\b{m.group(1)}\.put\(\s*(\d+)\s*,", self.src_all)
            return [int(p) for p in puts] or None
        m = re.fullmatch(r"(\w+)\[[^\]]*\]", expr)  # ARR[i]: any element of a one-dimensional int[] constant
        return self.q.resolve(m.group(1)) if m and m.group(1) in self.q.arrays else self.q.resolve(expr)

    def text(self, expr):
        """String an argument stands for: a literal or a String constant, else None."""
        expr = expr.strip()
        m = re.fullmatch(r'"((?:[^"\\\n]|\\.)*)"', expr)
        return m.group(1) if m else self.strs.get(expr)

    def html_ok(self, ix, name):
        if name.startswith("data/"):
            return name in ix.html_files
        return f"data/scripts/{self.pkg}/{name}" in ix.html_files or f"data/scripts/quests/{self.name}/{name}" in ix.html_files

    def registered(self, qv, methods):
        """(ids, complete): ids registered through the given add*Id methods; complete is False when an argument could not be read."""
        out, complete = set(), True
        for meth in methods:
            for _, args in qv.calls(self.src, meth):
                for a in args:
                    r = self.ids(a)
                    if r is None:
                        complete = False
                    else:
                        out.update(r)
        return out, complete


def zones(ix):
    """zone id -> (type, name), plus the set of names. ZoneManager.parseDocument: <list enabled="false"> is skipped, id attribute, type = zone class."""
    by_id, names = {}, {}
    for f in sorted((ix.data / "zones").rglob("*.xml")):
        try:
            root = ET.fromstring(read(f))
        except ET.ParseError:
            continue
        if root.get("enabled", "true").lower() == "false":
            continue
        for z in root.iter("zone"):
            if z.get("id") and z.get("type"):
                by_id[int(z.get("id"))] = (z.get("type"), z.get("name"))
            if z.get("name"):
                names.setdefault(z.get("name"), set()).add(z.get("type"))
    return by_id, names


def doors(ix):
    return {int(e.get("id")) for e in ET.fromstring(read(ix.data / "Doors.xml")).iter("door") if e.get("id")}


def scan(ix):
    qv = _load_qv(ix.game)
    classes = ix.script_classes
    out, seen = [], set()

    def add(check, key, path, line, msg):
        if (check, key) not in seen:
            seen.add((check, key))
            out.append({"check": check, "key": key, "file": ix.rel(path), "line": line, "message": msg})

    scripts = {}
    for java in sorted(ix.scripts.rglob("*.java")):
        if java.relative_to(ix.scripts).parts[0] in SKIP_DIRS:
            continue
        s = Script(qv, ix, java, classes)
        scripts[s.name] = s
    zone_by_id, zone_names = zones(ix)
    door_ids = doors(ix)
    npc_ids, item_ids = set(ix.npcs), set(ix.items)

    for s in scripts.values():
        src = s.src

        # ---- html literals
        for m in HTML_LIT.finditer(src):
            lit = m.group(1)
            after = src[m.end():m.end() + 6].lstrip()
            before = src[max(0, m.start() - 90):m.start()]
            line = line_of(src, m.start())
            if after.startswith("+"):
                continue  # built name
            plus = re.search(r"(\w+)\s*\+\s*$", before)
            pluseq = re.search(r"(\w+)\s*\+=\s*$", before)
            if re.search(ID_EXPR + r"\s*\+\s*$", before) or pluseq:
                sep = ""
                if pluseq:
                    init = re.search(rf'\b{pluseq.group(1)}\s*=\s*{ID_EXPR}\s*\+\s*"([^"]*)"\s*;', s.src_all)
                    if not init:
                        continue
                    sep = init.group(1)
                talk, complete = s.registered(qv, TALK_REG)
                if not talk or not complete:
                    continue  # shortcut: NPC set unknown (config/dynamic ids), page names not checked
                pre = re.search(r'"([^"\n]*)"\s*\+\s*' + ID_EXPR + r"\s*\+\s*$", before)  # "data/html/default/" + npc.getId() + ".htm"
                prefix = pre.group(1) if pre else ""
                # shortcut: a branch may be gated per NPC (instanceof, id switch), so only "no registered NPC has the page" is reported
                if not any(s.html_ok(ix, f"{prefix}{i}{sep}{lit}") for i in talk):
                    add("NPC_PAGE_MISSING", f"{s.rel}:{sep}{lit}", s.java, line, f'"{sep}{lit}" is appended to the NPC id but none of the {len(talk)} registered NPCs has a page <id>{sep}{lit}')
                continue
            if plus:
                const = s.strs.get(plus.group(1))
                if const is None:
                    continue
                lit = const + lit
            elif re.match(r"\s*:", src[m.end():]) and re.search(r"\bcase\s*$", before):
                if not s.q.echoes:
                    continue  # event label of a script that does not echo it as a page
            if lit[0] in "-_." or s.html_ok(ix, lit):
                continue
            add("MISSING_HTML", f"{s.rel}:{lit}", s.java, line, f'"{lit}" has no file (looked in data/scripts/{s.pkg}/ and data/scripts/quests/{s.name}/)')

        # ---- timers
        for pos, args in qv.calls(src, "startQuestTimer"):
            if not args or src[max(0, pos - 1):pos] == ".":
                continue
            built = re.match(r'("(?:[^"\\\n]|\\.)*"|\w+)\s*\+', args[0])  # "Prefix" + id: the handler must match the prefix
            name = s.text(built.group(1) if built else args[0])
            if not name or not s.is_script:
                continue
            if built:
                ok = s.q.splits or any(h.startswith(name) for h in s.handled) or any(p.startswith(name) or name.startswith(p) for p in s.q.prefixes)
            else:
                ok = name in s.handled or any(name.startswith(p) for p in s.q.prefixes)
            if not ok and not s.q.echoes and not s.event_ignored:
                add("TIMER_UNHANDLED", f"{s.rel}:{name}", s.java, line_of(src, pos), f'startQuestTimer("{name}") but onEvent never handles "{name}": the timer does nothing')

        # ---- NPC ids
        for meth in NPC_REG:
            for pos, args in qv.calls(src, meth):
                for a in args:
                    for i in s.ids(a) or []:
                        if i not in npc_ids:
                            add("UNKNOWN_NPC", f"{s.rel}:{meth}:{i}", s.java, line_of(src, pos), f"{meth}({a}) = {i}: no NPC with that id in stats/npcs")
        for pos, args in qv.calls(src, "addSpawn"):
            pick = next((s.ids(a) for a in args[:2] if s.ids(a)), None)
            for i in pick or []:
                if i not in npc_ids:
                    add("UNKNOWN_NPC", f"{s.rel}:addSpawn:{i}", s.java, line_of(src, pos), f"addSpawn(... {i} ...): no NPC with that id in stats/npcs, the spawn returns null")
        for pos, args in qv.calls(src, "getTemplate"):
            if receiver(src, pos, "NpcData"):
                for i in s.ids(args[0]) or [] if args else []:
                    if i not in npc_ids:
                        add("UNKNOWN_NPC", f"{s.rel}:getTemplate:{i}", s.java, line_of(src, pos), f"NpcData.getTemplate({i}): no NPC with that id")
            elif receiver(src, pos, "ItemData"):
                for i in s.ids(args[0]) or [] if args else []:
                    if i > 0 and i not in item_ids:
                        add("UNKNOWN_ITEM", f"{s.rel}:getTemplate:{i}", s.java, line_of(src, pos), f"ItemData.getTemplate({i}): no item with that id in stats/items")

        # ---- item ids
        for meth, (lo, hi) in ITEM_CALLS.items():
            for pos, args in qv.calls(src, meth):
                for a in args[lo:hi]:
                    for i in s.ids(a) or []:
                        if i > 0 and i not in item_ids:
                            add("UNKNOWN_ITEM", f"{s.rel}:{meth}:{i}", s.java, line_of(src, pos), f"{meth}(... {a} ...) = item {i}: no item with that id in stats/items")
        for pos, args in qv.calls(src, "takeItems"):
            for a in (args[1:2] if len(args) == 3 else args[2:]):
                for i in s.ids(a) or []:
                    if i > 0 and i not in item_ids:
                        add("UNKNOWN_ITEM", f"{s.rel}:takeItems:{i}", s.java, line_of(src, pos), f"takeItems(... {a} ...) = item {i}: no item with that id in stats/items")
        for pos, args in qv.calls(src, "ItemHolder"):
            if src[max(0, pos - 4):pos] == "new " and args:
                for i in s.ids(args[0]) or []:
                    if i > 0 and i not in item_ids:
                        add("UNKNOWN_ITEM", f"{s.rel}:ItemHolder:{i}", s.java, line_of(src, pos), f"new ItemHolder({args[0]}...) = item {i}: no item with that id in stats/items")

        # ---- doors and zones
        for pos, args in qv.calls(src, "getDoor"):
            if receiver(src, pos, "DoorData"):
                for i in s.ids(args[0]) or [] if args else []:
                    if i not in door_ids:
                        add("UNKNOWN_DOOR", f"{s.rel}:{i}", s.java, line_of(src, pos), f"getDoor({args[0]}) = {i}: no door with that id in Doors.xml")
        for pos, args in qv.calls(src, "getZoneById"):
            if not args:
                continue
            for i in s.ids(args[0]) or []:
                z = zone_by_id.get(i)
                cls = re.fullmatch(r"(\w+)\.class", args[1]) if len(args) > 1 else None
                if z is None:
                    add("UNKNOWN_ZONE", f"{s.rel}:id:{i}", s.java, line_of(src, pos), f"getZoneById({args[0]}) = {i}: no zone with that id in data/zones")
                elif cls and z[0] != cls.group(1):
                    add("UNKNOWN_ZONE", f"{s.rel}:id:{i}:{cls.group(1)}", s.java, line_of(src, pos), f"getZoneById({i}, {cls.group(1)}.class): zone {i} is a {z[0]}, so this returns null")
        for pos, args in qv.calls(src, "getZoneByName"):
            name = s.text(args[0]) if args else None
            if name is not None:
                cls = re.fullmatch(r"(\w+)\.class", args[1]) if len(args) > 1 else None
                if name not in zone_names:
                    add("UNKNOWN_ZONE", f"{s.rel}:name:{name}", s.java, line_of(src, pos), f'getZoneByName("{name}"): no zone with that name in data/zones')
                elif cls and cls.group(1) not in zone_names[name]:
                    add("UNKNOWN_ZONE", f"{s.rel}:name:{name}:{cls.group(1)}", s.java, line_of(src, pos), f'getZoneByName("{name}", {cls.group(1)}.class): that zone is a {", ".join(sorted(zone_names[name]))}')
        for meth in ZONE_REG:
            for pos, args in qv.calls(src, meth):
                for a in args:
                    for i in s.ids(a) or []:
                        if i not in zone_by_id:
                            add("UNKNOWN_ZONE", f"{s.rel}:{meth}:{i}", s.java, line_of(src, pos), f"{meth}({a}) = {i}: no zone with that id in data/zones, the listener never fires")

        # ---- skills
        for pos, args in qv.calls(src, "getSkill"):
            if receiver(src, pos, "SkillData"):
                add_skill(ix, s, add, src, pos, args)
        for pos, args in qv.calls(src, "SkillHolder"):
            if src[max(0, pos - 4):pos] == "new ":
                add_skill(ix, s, add, src, pos, args)

    # ---- html links
    page_dirs = ix.scripts
    for page in sorted(ix.data.rglob("*.htm*")):
        text = read(page)
        in_scripts = page_dirs in page.parents
        rel = str(page.relative_to(ix.data)).replace("\\", "/")
        for m in LINK.finditer(text):
            double, target, event = m.group(1).lower().count("bypass") > 1, m.group(2), (m.group(3) or "").strip()
            line = line_of(text, m.start())
            if double:
                add("LINK_DOUBLE_H", f"{rel}:{target}:{event}", page, line, f'link to {target} {event!r} has a doubled "bypass -h": the cached command starts with "bypass", which no handler accepts')
            cls = classes.get(target)
            if cls is None:
                if not in_scripts:
                    add("LINK_TARGET", f"{rel}:{target}", page, line, f'link targets script "{target}" which does not exist')
                continue
            s = scripts.get(target)
            quest_target = s is None
            if quest_target and in_scripts:
                continue  # quest_validator covers quest pages and quest targets under scripts/
            if quest_target:
                if "/quests/" not in str(cls).replace("\\", "/"):
                    continue  # a handlers/ class: not a Script
                s = scripts[target] = Script(qv, ix, cls, classes)
            if not event or "%" in event or "$" in event:
                continue
            head = event.split()[0]
            is_html = bool(re.fullmatch(r"[\w\-]+\.html?", head))
            if is_html and s.q.echoes and not s.names_event(event):
                if not s.html_ok(ix, head):
                    add("LINK_EVENT_FILE", f"{rel}:{target}:{event}", page, line, f'event "{head}" is echoed as a page by {target} but the file does not exist')
            elif not s.names_event(event) and not (is_html and s.q.echoes) and event not in s.handled:
                add("LINK_EVENT_UNHANDLED", f"{rel}:{target}:{event}", page, line, f'event "{event}" is never named in {target}.java: the click does nothing')
    return out


def add_skill(ix, s, add, src, pos, args):
    if len(args) < 2:
        return
    ids, lvls = s.ids(args[0]), s.ids(args[1])
    for sid in ids or []:
        for lvl in lvls or []:
            if ix.skill_exists(sid, lvl) is False:
                what = "no skill with that id" if sid not in ix.skills else f"level {lvl} above its {ix.skills[sid]['levels']} levels"
                add("UNKNOWN_SKILL", f"{s.rel}:{sid}-{lvl}", s.java, line_of(src, pos), f"skill {sid} level {lvl}: {what}")
