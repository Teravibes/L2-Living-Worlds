"""refs: one id sweep over the XML data. Every id a data file points at (item, npc, skill) must exist, each rule citing the loader.

Java paths below are relative to java/org/l2jmobius/gameserver/ (J) or dist/game/data/scripts/handlers (H).
"""

import re
import sys
from pathlib import Path
import xml.etree.ElementTree as ET
from xml.parsers import expat

sys.path.insert(0, str(Path(__file__).resolve().parent))
from index import read  # noqa: E402

AREA = "refs"

CHECKS = {
    "DROP_ITEM_MISSING": "npc drop/spoil/group item id not in stats/items: loader logs 'Could not find drop' and skips it (J/data/xml/NpcData.java:581-590, 605-615)",
    "DROP_GROUP_SUM": "only when Rates.ini DropGroupIndependentRolls = False (default True, shipped True): item chances of one drop group add to more than 100: at x1 each item rolls the running total of the chance-sorted items before it and the group stops at the first hit, so a total over 100 cannot be honoured; with independent rolls every item rolls on its own and the sum is harmless (J/model/actor/templates/NpcTemplate.java:836-846, onePick; J/config/RatesConfig.java:251)",
    "NPC_SKILL_MISSING": "npc skillList skill/level missing: not added to the npc (id) or silently clamped to the max level (level) (J/data/xml/NpcData.java:447-466, J/data/xml/SkillData.java getSkill)",
    "MULTISELL_ITEM_MISSING": "multisell ingredient/production id that is neither an item nor -100/-200/-300 (J/data/xml/MultisellData.java:96-99 verify(), verifyIngredient)",
    "MULTISELL_NPC_MISSING": "multisell <npcs> entry is not an npc: the list can never be opened (J/data/xml/MultisellData.java:166-176 allowNpc, 321-335 isNpcAllowed)",
    "BUYLIST_ITEM_MISSING": "buylist item id not in stats/items: loader logs 'Item not found' and skips the row (J/data/xml/BuyListData.java:185-199)",
    "BUYLIST_NPC_MISSING": "buylist <npcs> entry is not an npc: the list can never be opened (J/data/xml/BuyListData.java:200-210)",
    "SKILLTREE_SKILL_MISSING": "skillTree skillId/skillLevel (or its prerequisite skill / required item) missing (J/data/xml/SkillTreeData.java:240-262, 397-445 getSkill)",
    "SKILLTREE_NAME_MISMATCH": "skillTree skillName differs from the skill the id resolves to (J/model/skill/holders/SkillLearn.java:75 skillName; a typo'd skillId)",
    "SKILLTREE_LEVEL_GAP": "skill level L>1 in a class tree chain without L-1 anywhere in that chain (parentClassId + common): a level is learnable only when the player holds L-1, level 1 when unknown (J/data/xml/SkillTreeData.java:403-420, 506-514)",
    "ARMORSET_REF_MISSING": "armor set piece item or set/shield/enchant6 skill missing (J/data/xml/ArmorSetData.java:62-157)",
    "RECIPE_REF_MISSING": "Recipes.xml recipe item, ingredient or production missing, or the recipe item lacks handler Recipes (J/data/xml/RecipeData.java:111-165, 273-285; H/items/Recipes.java:57)",
    "RECIPE_ORPHAN_ITEM": "item with handler Recipes that no Recipes.xml entry names (recipeId): using it does nothing (H/items/Recipes.java:57-60; J/data/xml/RecipeData.java getRecipeByItemId)",
    "ITEM_SKILL_MISSING": "item <skills> skill/level missing (J/util/DocumentItem.java:269-320, J/model/item/ItemTemplate.java:170-200)",
    "ITEM_HANDLER_UNKNOWN": "item handler name is not a class registered in MasterHandler 'Item Handlers': ItemHandler.getHandler returns null and use does nothing (H/MasterHandler.java:474-501; J/handler/ItemHandler.java:47-72)",
    "DATA_REF_MISSING": "henna, seeds, LevelUpCrystalData, EnchantItemData, CursedWeapons, initialEquipment, PetSkillData, pets, fishing, augmentation, SkillLearn, capsuled items: id not in items/npcs/skills (loaders cited in the message)",
    "XML_PARSE": "data XML that does not parse (stats, multisell, buylists, spawns, zones, teleporters, top-level data/*.xml): the loader logs 'Error parsing <file> at line' and skips the whole file (commons/util/IXmlReader.java:93-101)",
    "NAME_MISMATCH": "an id whose same-line (multisell: previous-line) <!-- name --> comment is the name of a different known item/npc/skill (a typo'd id)",
}

# Hits read by hand and found correct: (check, key) -> reason.
REVIEWED = {
    # PetSkillData.xml rows for pet npcs 14261-14264 / 14445-14448 / 14629-14632: no such npc is defined, so nothing ever looks the row up (PetSkillData.java:124 reads by the summon's own id)
    **{("DATA_REF_MISSING", f"PetSkillData.xml:{s}:pet skill npc:{n}"): "dead row: no npc with this id, no pet can use it"
       for ns, ss in ((range(14261, 14265), (4699, 4700, 4701)), (range(14445, 14449), (4702, 4703, 4704)), (range(14629, 14633), (4705, 4706, 4707))) for n in ns for s in ss},
    ("NAME_MISMATCH", "multisell/002.xml:002:production:7120"): "7117-7120 are the 'Scroll of Escape to <town>' series; the comment uses the older item 6663's wording",
    **{("NAME_MISMATCH", f"multisell/301660373.xml:301660373:production:{i}"): "the comment names the Sealed recipe (5744..5754, not in Recipes.xml); the produced 49xx recipe is the registered one and its own description says 'Sealed'"
       for i in (4953, 4959, 4958, 4998, 4992, 4993)},
    **{("NAME_MISMATCH", k): "item 61 drop comments: stale label, the id is what drops" for k in (
        'stats/npcs/20200-20299.xml:20216:drop group:61',
        'stats/npcs/20600-20699.xml:20603:drop group:61',
        'stats/npcs/20600-20699.xml:20631:drop group:61',
        'stats/npcs/20800-20899.xml:20832:drop group:61',
        'stats/npcs/20900-20999.xml:20937:drop group:61',
        'stats/npcs/21600-21699.xml:21602:drop group:61',
        'stats/npcs/21600-21699.xml:21603:drop group:61',
        'stats/npcs/21600-21699.xml:21690:drop group:61',
        'stats/npcs/21700-21799.xml:21704:drop group:61',
        'stats/npcs/25000-25099.xml:25041:drop group:61',
        'stats/npcs/25200-25299.xml:25223:drop group:61',
        'stats/npcs/25300-25399.xml:25385:drop group:61',
        'stats/npcs/25300-25399.xml:25391:drop group:61',
    )},
    ("RECIPE_REF_MISSING", "Recipes.xml:436:dup:5008"): "recipe 436 duplicates 138 (same recipe item 5008): harmless, recipe ids are saved in players' recipe books",
    **{("ITEM_SKILL_MISSING", f"stats/items/05300-05399.xml:{i}:item skill:{s}:L1"): "items 5342/5343 are unobtainable, the skill is never given" for i, s in ((5342, 2584), (5343, 2585))},
    ("RECIPE_ORPHAN_ITEM", "stats/items/03000-03099.xml:3038:orphan"): "3038 handler has no effect",
}

DROP_TYPES = ("drop", "spoil")  # DropType enum, J/model/actor/enums/npc/DropType.java
SPECIAL_MULTISELL = {-100, -200, -300}  # MultisellData.PC_CAFE_POINTS, CLAN_REPUTATION, FAME


class N:
    __slots__ = ("tag", "a", "kids", "line", "text")

    def __init__(self, tag, a, line):
        self.tag, self.a, self.kids, self.line, self.text = tag, a, [], line, ""

    def walk(self, tag=None):
        for k in self.kids:
            if tag is None or k.tag.lower() == tag.lower():
                yield k
            yield from (x for x in k.walk(tag))

    def child(self, tag):
        return [k for k in self.kids if k.tag.lower() == tag.lower()]  # NpcData/MultisellData match node names with equalsIgnoreCase / toLowerCase

    def int(self, name, default=None):
        v = self.a.get(name)
        try:
            return int(v)
        except (TypeError, ValueError):
            return default


_CACHE = {}


def load(path):
    """(root N, text lines) of an XML file with a line number on every element; (None, lines) if it does not parse."""
    path = Path(path)
    if path in _CACHE:
        return _CACHE[path]
    if not path.is_file():
        return None, []
    data = path.read_bytes()
    lines = data.decode("utf-8", "replace").splitlines()
    root = N("#root", {}, 0)
    stack = [root]
    p = expat.ParserCreate()

    def start(tag, attrs):
        n = N(tag, attrs, p.CurrentLineNumber)
        stack[-1].kids.append(n)
        stack.append(n)

    p.StartElementHandler = start
    p.EndElementHandler = lambda tag: stack.pop()
    p.CharacterDataHandler = lambda s: setattr(stack[-1], "text", stack[-1].text + s)
    try:
        p.Parse(data, True)
    except expat.ExpatError:
        root = None
    _CACHE[path] = (root, lines)
    return _CACHE[path]


def norm(s):
    return re.sub(r"[^a-z0-9]", "", s.lower().replace("&amp;", "&").replace("crt.", "critical"))


def same_name(a, b):
    na, nb = norm(a), norm(b)
    return not na or not nb or na == nb or na in nb or nb in na


class Ctx:
    def __init__(self, ix):
        self.ix = ix
        self.out = []
        self.cfg = {}
        for f in sorted(ix.config.glob("General.ini")) + sorted(ix.config.glob("Rates.ini")):
            for line in read(f).splitlines():
                m = re.match(r"\s*(\w+)\s*=\s*(\S*)", line)
                if m:
                    self.cfg[m.group(1)] = m.group(2)
        self.items, self.npcs, self.skills = dict(ix.items), dict(ix.npcs), dict(ix.skills)
        # shortcut: module data (dist/game/modules/*/data/{items,npcs,skills}) counts as loaded whether or not the module is enabled, when a flag check is wanted read ModuleManager
        for kind, store, extra in (("items", self.items, "item"), ("npcs", self.npcs, "npc"), ("skills", self.skills, "skill")):
            for f in sorted((ix.dist / "game" / "modules").glob(f"*/data/{kind}/**/*.xml")):
                root, _ = load(f)
                for e in (root.walk(extra) if root else ()):
                    if e.int("id") is not None:
                        store.setdefault(e.int("id"), {"name": e.a.get("name", ""), "levels": e.int("levels", 1)})
        self.names = {"item": {}, "npc": {}, "skill": {}}
        for kind, store in (("item", self.items), ("npc", self.npcs), ("skill", self.skills)):
            for i, v in store.items():
                n = norm(v["name"])
                if len(n) >= 4:
                    self.names[kind].setdefault(n, set()).add(i)

    def flag(self, key, default=False):
        v = self.cfg.get(key)
        return default if v is None else v.lower() == "true"

    def add(self, check, key, f, line, msg):
        self.out.append({"check": check, "key": key, "file": self.ix.rel(f), "line": line, "message": msg})

    def short(self, f):
        try:
            return str(Path(f).relative_to(self.ix.data))
        except ValueError:
            return str(f)

    def skill_state(self, sid, lvl):
        """ok / missing / clamped (level above the skill's levels: SkillData.getSkill returns the max level skill after a warning)."""
        s = self.skills.get(sid)
        if not s:
            return "missing"
        if lvl is None or lvl > 100:  # shortcut: enchant routes (levels 101+) not modelled, add when a check needs them
            return "ok"
        return "ok" if 1 <= lvl <= s["levels"] else "clamped"

    def comment(self, f, line, prev=False):
        lines = load(f)[1]
        if not line or line > len(lines):
            return None
        m = re.search(r"<!--\s*(.*?)\s*-->\s*$", lines[line - 1])
        if m:
            return m.group(1)
        if prev and line >= 2:
            m = re.fullmatch(r"\s*<!--\s*(.*?)\s*-->\s*", lines[line - 2])
            return m.group(1) if m else None
        return None

    def ref(self, check, kind, rid, f, line, owner, what, lvl=None, prev=False, miss_note="", names=True):
        """One id reference. Reports a missing id under `check`; for a present one, a comment naming a different thing as NAME_MISMATCH."""
        store = {"item": self.items, "npc": self.npcs, "skill": self.skills}[kind]
        key = f"{self.short(f)}:{owner}:{what}:{rid}" + (f":L{lvl}" if lvl else "")
        if kind == "skill":
            state = self.skill_state(rid, lvl)
            if state == "missing":
                self.add(check, key, f, line, f"{what}: {kind} {rid} does not exist{miss_note}")
                return
            if state == "clamped":
                self.add(check, key, f, line, f"{what}: skill {rid} level {lvl} is above its {store[rid]['levels']} levels (server uses level {store[rid]['levels']}){miss_note}")
        elif rid not in store:
            self.add(check, key, f, line, f"{what}: {kind} {rid} does not exist{miss_note}")
            return
        c = self.comment(f, line, prev) if names else None
        if not c:
            return
        ids = self.names[kind].get(norm(c))
        if ids and rid not in ids and not same_name(c, store[rid]["name"]):
            self.add("NAME_MISMATCH", key, f, line, f"{what}: {kind} {rid} is '{store[rid]['name']}' but its comment says '{c}' (id {sorted(ids)[:3]})")


# ---------------------------------------------------------------- npcs

def npcs_scan(c):
    for f in sorted((c.ix.data / "stats" / "npcs").rglob("*.xml")):
        root, _ = load(f)
        for npc in (root.walk("npc") if root else ()):
            nid = npc.int("id")
            if nid is None:
                continue
            for sl in npc.child("skillList"):
                for s in sl.child("skill"):
                    c.ref("NPC_SKILL_MISSING", "skill", s.int("id"), f, s.line, nid, "skillList", s.int("level"), names=False)  # comments there are per-level labels (4416 'Undead' = 'Animals' at level 4)
            for dl in npc.child("droplists"):
                for dt in dl.kids:
                    if dt.tag.lower() not in DROP_TYPES:
                        continue
                    for gi, g in enumerate(dt.child("group")):
                        total = 0.0
                        for it in g.child("item"):
                            c.ref("DROP_ITEM_MISSING", "item", it.int("id"), f, it.line, nid, dt.tag.lower() + " group")
                            try:
                                total += float(it.a.get("chance", "0"))
                            except ValueError:
                                pass
                        if total > 100.05 and not c.flag("DropGroupIndependentRolls", True):  # below 100 is normal: the rest of the group is 'nothing', e.g. one item at chance 70 in a group of 100
                            c.add("DROP_GROUP_SUM", f"{c.short(f)}:{nid}:{dt.tag.lower()}:group#{gi}", f, g.line,
                                  f"npc {nid} ({c.npcs[nid]['name']}) {dt.tag.lower()} group item chances add to {total:.4f}, above 100: the running total passes 100 so the last items' real chance is less than listed")
                    for it in dt.child("item"):
                        c.ref("DROP_ITEM_MISSING", "item", it.int("id"), f, it.line, nid, dt.tag.lower())


# ---------------------------------------------------------------- multisell / buylists

def lists_scan(c):
    ms_dirs = [c.ix.data / "multisell"] + ([c.ix.data / "multisell" / "custom"] if c.flag("CustomMultisellLoad") else [])
    bl_dirs = [c.ix.data / "buylists"] + ([c.ix.data / "buylists" / "custom"] if c.flag("CustomBuyListLoad") else [])
    for d in ms_dirs:
        for f in sorted(d.glob("*.xml")):
            if not re.fullmatch(r"\d+\.xml", f.name):
                continue
            root, _ = load(f)
            for e in (root.walk("npc") if root else ()):
                if e.kids == [] and e.text.strip().isdigit() and e.text.strip() and int(e.text) not in c.npcs:
                    c.add("MULTISELL_NPC_MISSING", f"{c.short(f)}:npc:{int(e.text)}", f, e.line, f"allowed npc {int(e.text)} does not exist")
            for e in (root.walk() if root else ()):
                if e.tag in ("ingredient", "production") and e.int("id") is not None:
                    if e.int("id") in SPECIAL_MULTISELL:
                        continue
                    c.ref("MULTISELL_ITEM_MISSING", "item", e.int("id"), f, e.line, f.stem, e.tag, prev=True)
    for d in bl_dirs:
        for f in sorted(d.glob("*.xml")):
            if not re.fullmatch(r"\d+\.xml", f.name):
                continue
            root, _ = load(f)
            for e in (root.walk("npc") if root else ()):
                if e.text.strip().isdigit() and int(e.text) not in c.npcs:
                    c.add("BUYLIST_NPC_MISSING", f"{c.short(f)}:npc:{int(e.text)}", f, e.line, f"allowed npc {int(e.text)} does not exist")
            for e in (root.child("list") if root else ()):
                for it in e.child("item"):
                    c.ref("BUYLIST_ITEM_MISSING", "item", it.int("id"), f, it.line, f.stem, "item")


# ---------------------------------------------------------------- skill trees

def skilltrees_scan(c):
    base = c.ix.data / "stats" / "players" / "skillTrees"
    trees = []  # (file, type, classId, parent, [(node)])
    parent = {}
    for f in sorted(base.rglob("*.xml")):
        root, _ = load(f)
        for t in (root.walk("skillTree") if root else ()):
            cid, par = t.int("classId"), t.int("parentClassId")
            if cid is not None and par is not None and cid != par and par > -1 and cid not in parent:
                parent[cid] = par
            trees.append((f, t.a.get("type"), cid, t))
    common = {(s.int("skillId"), s.int("skillLevel")) for f, ty, cid, t in trees if ty == "classSkillTree" and cid is None for s in t.child("skill")}
    own = {}
    for f, ty, cid, t in trees:
        if ty == "classSkillTree" and cid is not None:
            own.setdefault(cid, set()).update((s.int("skillId"), s.int("skillLevel")) for s in t.child("skill"))
    for f, ty, cid, t in trees:
        chain = set(common)
        if ty == "classSkillTree" and cid is not None:
            k, seen = cid, set()
            while k is not None and k not in seen:  # SkillTreeData.java:103-118 classSequence
                seen.add(k)
                chain |= own.get(k, set())
                k = parent.get(k)
        else:
            chain |= {(s.int("skillId"), s.int("skillLevel")) for s in t.child("skill")}
        for s in t.child("skill"):
            sid, lvl = s.int("skillId"), s.int("skillLevel")
            tree = f"{ty}{'' if cid is None else ' ' + str(cid)}"
            state = c.skill_state(sid, lvl)
            if state == "missing":
                c.add("SKILLTREE_SKILL_MISSING", f"{c.short(f)}:{tree}:skill:{sid}:L{lvl}", f, s.line, f"{tree}: skill {sid} does not exist")
            else:
                if state == "clamped":
                    c.add("SKILLTREE_SKILL_MISSING", f"{c.short(f)}:{tree}:skill:{sid}:L{lvl}", f, s.line, f"{tree}: skill {sid} level {lvl} is above its {c.skills[sid]['levels']} levels")
                nm = s.a.get("skillName", "")
                other = c.names["skill"].get(norm(nm), set())  # skillName is a per-level label ('Expertise C' on skill 239 'Expertise D'): only the name of another skill is a typo'd id
                if other and sid not in other and not same_name(nm, c.skills[sid]["name"]):
                    c.add("SKILLTREE_NAME_MISMATCH", f"{c.short(f)}:{tree}:name:{sid}:L{lvl}", f, s.line, f"{tree}: skillName '{nm}' but skill {sid} is '{c.skills[sid]['name']}' ('{nm}' is skill {sorted(other)[:3]})")
                if sid is not None and lvl is not None and lvl > 1 and lvl <= 100 and (sid, lvl - 1) not in chain:
                    c.add("SKILLTREE_LEVEL_GAP", f"{c.short(f)}:{tree}:gap:{sid}:L{lvl}", f, s.line, f"{tree}: {nm or sid} level {lvl} but level {lvl - 1} is not in this tree chain")
            for pr in s.child("preRequisiteSkill"):
                c.ref("SKILLTREE_SKILL_MISSING", "skill", pr.int("id"), f, pr.line, f"{tree}:{sid}", "preRequisiteSkill", pr.int("lvl"))
            for it in s.child("item"):
                c.ref("SKILLTREE_SKILL_MISSING", "item", it.int("id"), f, it.line, f"{tree}:{sid}", "required item")


# ---------------------------------------------------------------- items, armor sets, recipes

def items_scan(c):
    handlers = set()
    mhf = c.ix.scripts / "handlers" / "MasterHandler.java"
    mh = read(mhf) if mhf.is_file() else ""
    m = re.search(r"// Item Handlers(.*?)\n\t\t\},", mh, re.S)
    handlers = set(re.findall(r"(\w+)\.class", m.group(1))) if m else set()
    recipe_items = set()
    rroot, _ = load(c.ix.data / "Recipes.xml")
    for r in (rroot.walk("item") if rroot else ()):
        recipe_items.add(r.int("recipeId"))
    for f in sorted((c.ix.data / "stats" / "items").rglob("*.xml")):
        root, _ = load(f)
        for it in (root.walk("item") if root else ()):
            iid = it.int("id")
            if iid is None:
                continue
            for sks in it.child("skills"):
                for sk in sks.child("skill"):
                    c.ref("ITEM_SKILL_MISSING", "skill", sk.int("id"), f, sk.line, iid, "item skill", sk.int("level"))
            for caps in it.child("capsuled_items"):
                for cap in caps.child("item"):
                    c.ref("DATA_REF_MISSING", "item", cap.int("id"), f, cap.line, iid, "capsuled item (DocumentItem.java:322-333)")
            for s in it.child("set"):
                if s.a.get("name") == "handler":
                    h = s.a.get("val")
                    if h not in handlers:
                        c.add("ITEM_HANDLER_UNKNOWN", f"{c.short(f)}:{iid}:handler:{h}", f, s.line, f"item {iid} ({it.a.get('name')}) handler '{h}' is not a registered item handler")
                    elif h == "Recipes" and iid not in recipe_items:
                        c.add("RECIPE_ORPHAN_ITEM", f"{c.short(f)}:{iid}:orphan", f, s.line, f"item {iid} ({it.a.get('name')}) has handler Recipes but no Recipes.xml entry has recipeId {iid}")


def armorsets_scan(c):
    for f in sorted((c.ix.data / "stats" / "armorsets").glob("*.xml")):
        root, _ = load(f)
        for st in (root.walk("set") if root else ()):
            chest = st.child("chest")
            owner = chest[0].int("id") if chest else st.a.get("id")
            for e in st.kids:
                if e.tag in ("chest", "legs", "head", "gloves", "feet", "shield"):
                    c.ref("ARMORSET_REF_MISSING", "item", e.int("id"), f, e.line, owner, e.tag)
                elif e.tag in ("skill", "shield_skill", "enchant6skill"):
                    c.ref("ARMORSET_REF_MISSING", "skill", e.int("id"), f, e.line, owner, e.tag, e.int("level"))


def recipes_scan(c):
    f = c.ix.data / "Recipes.xml"
    root, _ = load(f)
    seen = {}
    for r in (root.walk("item") if root else ()):
        rid, item = r.int("id"), r.int("recipeId")
        c.ref("RECIPE_REF_MISSING", "item", item, f, r.line, rid, "recipe item")
        if item in c.items and c.items[item]["sets"].get("handler") != "Recipes":
            c.add("RECIPE_REF_MISSING", f"Recipes.xml:{rid}:handler:{item}", f, r.line, f"recipe {rid}: item {item} ({c.items[item]['name']}) has no handler Recipes, so it cannot be registered")
        if item in seen:
            c.add("RECIPE_REF_MISSING", f"Recipes.xml:{rid}:dup:{item}", f, r.line, f"recipe {rid}: recipe item {item} is already recipe {seen[item]} (getRecipeByItemId returns either)")
        seen[item] = rid
        for e in r.kids:
            if e.tag in ("ingredient", "production"):
                c.ref("RECIPE_REF_MISSING", "item", e.int("id"), f, e.line, rid, e.tag)


# ---------------------------------------------------------------- the other data files

def misc_scan(c):
    d = c.ix.data
    R = lambda *a, **k: c.ref("DATA_REF_MISSING", *a, **k)

    f = d / "stats" / "hennaList.xml"  # HennaData.java:90-130, Henna.java:49 dyeItemId
    root, _ = load(f)
    for h in (root.walk("henna") if root else ()):
        R("item", h.int("dyeItemId"), f, h.line, h.int("dyeId"), "henna dyeItemId")

    f = d / "Seeds.xml"  # CastleManorManager.java:127-160, Seed.java:46-53
    root, _ = load(f)
    for cr in (root.walk("crop") if root else ()):
        for a in ("id", "seedId", "mature_Id", "reward1", "reward2"):
            R("item", cr.int(a), f, cr.line, cr.int("seedId"), "seed " + a)

    f = d / "LevelUpCrystalData.xml"  # LevelUpCrystalData.java:128-180, 249-258 (a missing npc id is a NullPointerException at load)
    root, _ = load(f)
    for it in (root.walk("item") if root else ()):
        if it.int("npcId") is not None:
            R("npc", it.int("npcId"), f, it.line, "levelup", "crystal npc (NPE at load, LevelUpCrystalData.java:253)")
        else:
            R("item", it.int("itemId"), f, it.line, "levelup", "crystal itemId")
            R("item", it.int("leveledItemId"), f, it.line, "levelup", "crystal leveledItemId")

    f = d / "EnchantItemData.xml"  # EnchantItemData.java:91-111 (missing scroll: NullPointerException caught, scroll not loaded)
    root, _ = load(f)
    for e in (root.walk("enchant") if root else ()):
        R("item", e.int("id"), f, e.line, "scroll", "enchant scroll")
        for it in e.child("item"):
            R("item", it.int("id"), f, it.line, e.int("id"), "enchantable item")

    f = d / "CursedWeapons.xml"  # CursedWeaponsManager.java:105-120
    root, _ = load(f)
    for it in (root.walk("item") if root else ()):
        R("item", it.int("id"), f, it.line, "cursed", "cursed weapon item")
        R("skill", it.int("skillId"), f, it.line, it.int("id"), "cursed weapon skill", 1)

    f = d / "stats" / "players" / "initialEquipment.xml"  # InitialEquipmentData.java:43-50
    root, _ = load(f)
    for eq in (root.walk("equipment") if root else ()):
        for it in eq.child("item"):
            R("item", it.int("id"), f, it.line, eq.int("classId"), "initial item")

    f = d / "PetSkillData.xml"  # PetSkillData.java:94-122 (level 0 is looked up as 1)
    root, _ = load(f)
    for s in (root.walk("skill") if root else ()):
        R("npc", s.int("npcId"), f, s.line, s.int("skillId"), "pet skill npc")
        c.ref("DATA_REF_MISSING", "skill", s.int("skillId"), f, s.line, s.int("npcId"), "pet skill", s.int("skillLevel") or 1)

    for f in sorted((d / "stats" / "pets").glob("*.xml")):  # PetDataTable.java:70-125
        root, _ = load(f)
        for p in (root.walk("pet") if root else ()):
            pid = p.int("id")
            R("npc", pid, f, p.line, pid, "pet npc")
            if p.int("itemId") != -1:  # -1 = no control item (wyvern mount), nothing looks it up
                R("item", p.int("itemId"), f, p.line, pid, "pet control item")
            for s in p.child("set"):
                if s.a.get("name") == "food":
                    for fid in s.a.get("val", "").split(";"):
                        if fid.strip().isdigit():
                            R("item", int(fid), f, s.line, pid, "pet food")
            for sk in p.walk("skill"):
                R("skill", sk.int("skillId"), f, sk.line, pid, "pet skill", sk.int("skillLevel") or 1, names=False)  # level 0 = by pet level, PetData.java:204-222

    fish = d / "stats" / "fishing"  # Fish.java:52, FishingRod.java:40, FishingMonster.java:40
    for fname, tag, attr, kind in (("fishes.xml", "fish", "itemId", "item"), ("fishingRods.xml", "fishingRod", "fishingRodItemId", "item"), ("fishingMonsters.xml", "fishingMonster", "fishingMonsterId", "npc")):
        f = fish / fname
        root, _ = load(f)
        for e in (root.walk(tag) if root else ()):
            R(kind, e.int(attr), f, e.line, fname, attr)

    aug = d / "stats" / "augmentation"  # AugmentationData.java:221-272, 332-335; OptionData.java:107-165
    f = aug / "augmentation_skillmap.xml"
    root, _ = load(f)
    for a in (root.walk("augmentation") if root else ()):
        sk, lv = a.child("skillId"), a.child("skillLevel")
        if sk and lv:
            R("skill", int(sk[0].a.get("val", 0)), f, sk[0].line, a.int("id"), "augmentation skill", int(lv[0].a.get("val", 0)))
    f = aug / "retailchances.xml"
    root, _ = load(f)
    for s in (root.walk("stone") if root else ()):
        R("item", s.int("id"), f, s.line, "retailchances", "life stone")
    for f in sorted((aug / "options").glob("*.xml")):
        root, _ = load(f)
        for o in (root.walk("option") if root else ()):
            for e in o.kids:
                if e.tag in ("active_skill", "passive_skill", "attack_skill", "magic_skill", "critical_skill"):
                    R("skill", e.int("id"), f, e.line, o.int("id"), "option " + e.tag, e.int("level"))

    f = d / "SkillLearn.xml"  # SkillLearnData.java:60-80
    root, _ = load(f)
    for n in (root.walk("npc") if root else ()):
        R("npc", n.int("id"), f, n.line, "skilllearn", "skill trainer npc")


XML_DIRS = ("stats", "multisell", "buylists", "spawns", "zones", "teleporters")


def xml_parse_scan(c):
    data = c.ix.data
    for f in sorted([*data.glob("*.xml"), *(p for d in XML_DIRS for p in (data / d).rglob("*.xml"))]):
        try:
            ET.parse(f)
        except ET.ParseError as e:
            c.add("XML_PARSE", c.short(f), f, e.position[0], f"file does not parse and the server skips it whole: {e}")


def scan(ix):
    c = Ctx(ix)
    xml_parse_scan(c)
    for fn in (npcs_scan, lists_scan, skilltrees_scan, items_scan, armorsets_scan, recipes_scan, misc_scan):
        fn(c)
    return c.out
