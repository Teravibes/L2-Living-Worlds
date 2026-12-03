"""Shared game-data index for the data validators: every id a reference can point at, read once from the game folder.

Read-only. Nothing here decides what is a bug; check_*.py modules do, each citing the Java that defines the rule.
"""

import re
import xml.etree.ElementTree as ET
from functools import cached_property
from pathlib import Path


def read(path):
    return Path(path).read_text(encoding="utf-8", errors="replace")


def line_of(text, pos):
    return text.count("\n", 0, pos) + 1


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
        elif c == "'" and i + 2 < n:
            j = i + 1
            while j < n and src[j] not in "'\n":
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


def xml_elements(path, tag, top=False):
    """(element, line) for every <tag> in an XML file; line found by matching the opening tags in order.
    top=True keeps only children of the root (an <npc> template, not an <npc id count> minion entry nested inside one)."""
    text = read(path)
    try:
        root = ET.fromstring(text)
    except ET.ParseError:
        return []
    text_nc = re.sub(r"<!--.*?-->", lambda m: " " * len(m.group(0)), text, flags=re.S)
    starts = [m.start() for m in re.finditer(rf"<{tag}[\s>/]", text_nc)]
    elems = list(root.iter(tag))
    keep = set(map(id, root.findall(tag))) if top else None
    pairs = [(e, line_of(text, p)) for e, p in zip(elems, starts)] if len(starts) == len(elems) else [(e, 0) for e in elems]
    return [(e, ln) for e, ln in pairs if keep is None or id(e) in keep]


def comment_after(text, pos):
    """The <!-- name --> comment that follows a tag on the same line, stripped; None when there is none."""
    end = text.find("\n", pos)
    m = re.search(r"<!--\s*(.*?)\s*-->", text[pos:end if end >= 0 else len(text)])
    return m.group(1) if m else None


class Index:
    def __init__(self, game):
        self.game = Path(game)
        self.dist = self.game / "dist"
        self.data = self.dist / "game" / "data"
        self.scripts = self.data / "scripts"
        self.html = self.data / "html"
        self.java = self.game / "java"
        self.config = self.dist / "game" / "config"

    def rel(self, path):
        try:
            return str(Path(path).relative_to(self.game))
        except ValueError:
            return str(path)

    @cached_property
    def items(self):
        """id -> {name, type, sets, skills [(id, level)], file, line}. Custom item folders included (the loader reads stats/items recursively)."""
        out = {}
        for f in sorted((self.data / "stats" / "items").rglob("*.xml")):
            for e, line in xml_elements(f, "item", top=True):
                if e.get("id") is None:
                    continue
                sets = {s.get("name"): s.get("val") for s in e.findall("set")}
                skills = [(int(s.get("id")), int(s.get("level", "1"))) for s in e.findall("./skills/skill")]
                out[int(e.get("id"))] = {"name": e.get("name", ""), "type": e.get("type", ""), "sets": sets, "skills": skills, "file": f, "line": line}
        return out

    @cached_property
    def npcs(self):
        """id -> {name, type, level, elem, file, line}."""
        out = {}
        for f in sorted((self.data / "stats" / "npcs").rglob("*.xml")):
            for e, line in xml_elements(f, "npc", top=True):
                if e.get("id") is None:
                    continue
                out[int(e.get("id"))] = {"name": e.get("name", ""), "type": e.get("type", ""), "level": int(e.get("level", "0") or 0), "elem": e, "file": f, "line": line}
        return out

    @cached_property
    def skills(self):
        """id -> {name, levels, enchant (set of enchant level numbers, e.g. 101..), file, line}."""
        out = {}
        for f in sorted((self.data / "stats" / "skills").rglob("*.xml")):
            for e, line in xml_elements(f, "skill", top=True):
                if e.get("id") is None or e.get("levels") is None:
                    continue
                out[int(e.get("id"))] = {"name": e.get("name", ""), "levels": int(e.get("levels")), "elem": e, "file": f, "line": line}
        return out

    def skill_exists(self, sid, level=1):
        """True when the skill id exists and level is within its base levels. Enchant levels (> 100) return None: not checked here."""
        s = self.skills.get(sid)
        if not s:
            return False
        if level > 100:
            return None  # shortcut: enchant routes not modelled, add when a check needs them
        return level <= s["levels"]

    @cached_property
    def multisells(self):
        """list id -> file. MultisellData: files named <digits>.xml, id = file name (MultisellData.java)."""
        return {int(f.stem): f for f in (self.data / "multisell").rglob("*.xml") if re.fullmatch(r"\d+", f.stem)}

    @cached_property
    def buylists(self):
        """list id -> file. BuyListData: id = file name without .xml (BuyListData.java)."""
        return {int(f.stem): f for f in (self.data / "buylists").rglob("*.xml") if re.fullmatch(r"\d+", f.stem)}

    @cached_property
    def html_files(self):
        """Paths of every page, relative to dist/game ("data/html/merchant/30001.htm"), as HtmCache keys them."""
        base = self.dist / "game"
        return {str(p.relative_to(base)).replace("\\", "/") for p in self.data.rglob("*.htm*")}

    @cached_property
    def script_classes(self):
        """class name -> .java file, every script under data/scripts."""
        return {p.stem: p for p in self.scripts.rglob("*.java")}

    @cached_property
    def core_classes(self):
        return {p.stem: p for p in self.java.rglob("*.java")}
