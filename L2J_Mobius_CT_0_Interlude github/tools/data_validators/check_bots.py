"""Bots area: Living Worlds bot data (phantom playstyles, buff lists, fake-player behaviour, walking routes, bot clans,
module TSV/XML tables) and the item/skill/npc ids the bot Java hard-codes.

Every check cites the Java that reads the file. Paths are relative to the game folder (the folder holding dist/ and java/).
"""

import csv
import re
import xml.etree.ElementTree as ET

from index import comment_after, line_of, read, strip_comments

AREA = "bots"

CHECKS = {
    "PLAYSTYLE_SKILL_MISSING": "PhantomPlaystyles.xml <skill id> not in stats/skills: the entry can never be cast (PhantomPlaystyleEngine.java:278,304,418 need npc.getKnownSkill(id) != null)",
    "PLAYSTYLE_NAME_MISMATCH": "PhantomPlaystyles.xml <skill name=> (documentation only, header of the file) names a different skill than the id (a typo'd id casts another skill)",
    "PLAYSTYLE_CLASS_ROLE": "PhantomPlaystyles.xml classIds not a PlayerClass id, role not a PartyRole (compared as a string, PhantomPlaystyleData.java:256,321), class+role claimed twice (:340), or minLevel > maxLevel (appliesAt, :152)",
    "PLAYSTYLE_UNLEARNABLE": "PhantomPlaystyles.xml skill that no class of its classIds (or their parentClassId chain, SkillTreeData.java:150-160,355) ever learns: dead entry",
    "BUFFLIST_SKILL_MISSING": "SchemeBufferSkills.xml buff id/level (SchemeBufferTable.java:386-398) or SellBuffData.xml skill id (SellBuffsManager.java:80) not in stats/skills",
    "BUFFLIST_NAME_MISMATCH": "SchemeBufferSkills.xml / SellBuffData.xml <!-- Name --> comment names a different skill than the id",
    "BUFFLIST_DUPLICATE": "SchemeBufferSkills.xml same skill id twice in one category: the later row silently replaces the earlier (SchemeBufferTable.java:393-399, Map.put by skillId)",
    "FPB_REF": "FakePlayerBehavior.xml population profile not defined (FakePlayerBehaviorManager.java:349,534 -> no profile, no walking), race not in Race enum (:361), store not supported (:375,386), route not a data/routes file (RouteData.java:77), duplicate profile name (:314 put)",
    "ROUTE_TARGET": "Routes.xml <target> npc id missing (silently skipped, WalkingManager.java:179), no enabled spawn at exactly spawnX/Y/Z (NpcRoutesHolder.getRouteName matches the spawn location), or two routes on one (id, spawn) (NpcRoutesHolder.java:41 put)",
    "BOTCLAN_REF": "BotClans.xml crest file missing (BotClanManager.java:321 loadCrest -> clan shows no crest), alliance leader/member key unknown (:208,:232), clan key duplicate (:140), clan in two alliances (:214,:238), name over 16 characters (file header)",
    "GEAR_RANK_ITEM": "armor_ranks.tsv chest id missing, not the chest of an armor set (GearCatalog.readSet -> ArmorSetData.getSet(chestId) null: no set pieces), body part not chest/fullbody, grade column differs from the item's crystal_type, unknown role (GearRules.table:125-165 skips unreadable lines silently)",
    "RECIPE_GOAL": "recipe_goals.tsv recipe item id not a Recipes.xml recipeId (LivingPopulationManager.java:2641), town not in zones.xml (ZoneCatalog.town), grade differs from the recipe product's grade (RecipeGoals.java:104-125)",
    "QUEST_TSV_ID": "modules/living-population/data/fight/*.tsv npc/monster/item/class id missing (ColdQuest.java:598-620 reads npc_id, monster_ids, item_id, gives, takes, reward_items; an unknown monster parks the quest on a timer, :531)",
    "ZONES_REF": "zones.xml / quests.xml / quest_places.xml / town_walks.xml: npc or item id missing, class id invalid, master script missing, town name unknown (ZoneCatalog.java:1100-1224, QuestBook.java, TownWalks.java)",
    "ZONES_NO_SPAWN": "zones.xml monster npc that no enabled spawn file spawns (SpawnData.java:205 enabled, :checkTemplate), or a town NPC with no spawn at its x/y/z: the bots' hunt/visit target is gone",
    "POPULATION_NO_MONSTER": "PhantomPopulations.xml field hunter group with no enabled monster spawn inside its area (the hunters auto-target monsters near them, AutoPlay.ini ShortRange/LongRange)",
    "JAVA_ID_CONST": "livingpop/Phantom*/FakePlayer*/BotClan* Java id constant (item/skill/npc by how it is used) not in the datapack or whose trailing comment names another thing",
}

# Hits read by hand and found correct: (check, key) -> reason.
REVIEWED = {
    ("BUFFLIST_NAME_MISMATCH", "SellBuffData.xml:1393"): "1393 is Unholy Resistance (dark resist, SchemeBufferSkills.xml:89 says so); the later-chronicle name in the comment is the same buff",
    ("ROUTE_TARGET", "Routes.xml:rune_ghost1b:31525"): "dead data: Q21 spawns the page elsewhere and walks it itself",
}

PLAYER_CLASS = "java/org/l2jmobius/gameserver/model/actor/enums/player/PlayerClass.java"
PARTY_ROLE = "java/org/l2jmobius/gameserver/managers/PhantomManager.java"
RACE = "java/org/l2jmobius/gameserver/model/actor/enums/creature/Race.java"
PREV_GRADE = {"D": "NONE", "C": "D", "B": "C", "A": "B", "S": "A"}
MODULE = "dist/game/modules/living-population/data"


def F(ix, check, key, path, line, message):
    return {"check": check, "key": key, "file": ix.rel(path), "line": line, "message": message}


def spans(text):
    return [(m.start(), m.end()) for m in re.finditer(r"<!--.*?-->", text, re.S)]


def tags(text, name):
    """(attrs, line, trailing comment) for every <name .../> outside XML comments."""
    dead = spans(text)
    out = []
    for m in re.finditer(r"<%s\b([^>]*?)/?>" % name, text):
        if any(a <= m.start() < b for a, b in dead):
            continue
        attrs = dict(re.findall(r"([\w:]+)\s*=\s*\"([^\"]*)\"", m.group(1)))
        out.append((attrs, line_of(text, m.start()), comment_after(text, m.end())))
    return out


def blank(text):
    """Text with XML comments blanked (newlines kept), so a documented example tag is never read as data."""
    return re.sub(r"<!--.*?-->", lambda m: re.sub(r"[^\n]", " ", m.group(0)), text, flags=re.S)


def words(s):
    return {w for w in re.findall(r"[a-z0-9]+", s.lower()) if len(w) >= 3}


def agree(label, real):
    """True when a label (comment / name attr) plausibly names the thing the id resolves to."""
    a, b = re.sub(r"[^a-z0-9]", "", label.lower()), re.sub(r"[^a-z0-9]", "", real.lower())
    if not a or not b:
        return True
    return a in b or b in a or bool(words(label) & words(real))


def ints(s):
    return [int(x) for x in re.findall(r"-?\d+", s or "")]


class World:
    """Everything cross-file the checks need, built once."""

    def __init__(self, ix):
        self.ix = ix
        self.classes = {int(i) for i in re.findall(r"^\s*[A-Z_0-9]+\((\d+),", read(ix.game / PLAYER_CLASS), re.M)}
        src = read(ix.game / PARTY_ROLE)
        block = src[src.index("enum PartyRole"):]
        block = block[:block.index("final boolean mage")]
        self.roles = set(re.findall(r"^\s*([A-Z_]+)\(", block, re.M))
        self.races = set(re.findall(r"^\s*([A-Z_]+)[,;(]", read(ix.game / RACE)[read(ix.game / RACE).index("enum Race"):], re.M))
        self.recipe_items = {}
        for e, _ in __import__("index").xml_elements(ix.data / "Recipes.xml", "item"):
            rid = e.get("recipeId")
            prod = e.find("production")
            if rid and prod is not None:
                self.recipe_items[int(rid)] = int(prod.get("id"))
        self._spawns()
        self._trees()

    def _spawns(self):
        """Enabled spawn files (SpawnData.parseDocument): npc ids that spawn, fixed (id,x,y,z), monster territories."""
        ix = self.ix
        self.spawned, self.fixed, self.territories = set(), set(), []
        # RaidBossSpawnManager.java:86-91 spawns every raidboss_spawnlist row at loc_x/y/z (Spawn.getLocation is what NpcRoutesHolder keys on).
        sql = ix.dist / "db_installer" / "sql" / "game" / "raidboss_spawnlist.sql"
        if sql.is_file():
            for m in re.finditer(r"^\((\d+),(-?\d+),(-?\d+),(-?\d+),", read(sql), re.M):
                self.spawned.add(int(m.group(1)))
                self.fixed.add(tuple(int(g) for g in m.groups()))
        for f in sorted((ix.data / "spawns").rglob("*.xml")):
            try:
                root = ET.fromstring(read(f))
            except ET.ParseError:
                continue
            if root.get("enabled", "false").lower() != "true":
                continue
            for sp in root.iter("spawn"):
                ids = set()
                for n in sp.findall("npc"):
                    nid = int(n.get("id"))
                    t = ix.npcs.get(nid)
                    if not t or t["type"] in ("SiegeGuard", "RaidBoss"):
                        continue  # SpawnData.checkTemplate: no template, or not spawned
                    ids.add(nid)
                    self.spawned.add(nid)
                    if n.get("x") is not None:
                        self.fixed.add((nid, int(n.get("x")), int(n.get("y")), int(n.get("z"))))
                mons = {i for i in ids if ix.npcs[i]["type"] == "Monster"}
                if mons:
                    for terr in sp.findall("territory"):
                        pts = [(int(n.get("x")), int(n.get("y"))) for n in terr.findall("node")]
                        if pts:
                            self.territories.append((min(p[0] for p in pts), max(p[0] for p in pts), min(p[1] for p in pts), max(p[1] for p in pts)))
                    for n in sp.findall("npc"):
                        if n.get("x") is not None and int(n.get("id")) in mons:
                            self.territories.append((int(n.get("x")), int(n.get("x")), int(n.get("y")), int(n.get("y"))))

    def _trees(self):
        """class id -> skill ids its tree and its parentClassId chain teach (SkillTreeData.java:150-160)."""
        own, parent = {}, {}
        for f in sorted((self.ix.data / "stats" / "players" / "skillTrees").rglob("*.xml")):
            for e in ET.fromstring(read(f)).iter("skillTree"):
                if e.get("type") != "classSkillTree" or e.get("classId") is None:
                    continue
                cid = int(e.get("classId"))
                own.setdefault(cid, set()).update(int(s.get("skillId")) for s in e.findall("skill"))
                if e.get("parentClassId") is not None and int(e.get("parentClassId")) != cid:
                    parent.setdefault(cid, int(e.get("parentClassId")))
        self.learn = {}
        for cid in own:
            seen, c = set(), cid
            while c is not None and c not in seen:
                seen.add(c)
                self.learn.setdefault(cid, set()).update(own.get(c, ()))
                c = parent.get(c)


# ---------------------------------------------------------------------------------------------------------------- playstyles
def playstyles(ix, w, out):
    path = ix.data / "PhantomPlaystyles.xml"
    text = read(path)
    dead = spans(text)
    claimed = {}
    for m in re.finditer(r"<playstyle\b([^>]*?)(?:/>|>(.*?)</playstyle>)", text, re.S):  # self-closing form must not swallow the next playstyle
        if any(a <= m.start() < b for a, b in dead):
            continue
        attrs = dict(re.findall(r"([\w:]+)\s*=\s*\"([^\"]*)\"", m.group(1)))
        pname, line0 = attrs.get("name", "unnamed"), line_of(text, m.start())
        cids = []
        for tok in attrs.get("classIds", "").split(","):
            tok = tok.strip()
            if not tok.isdigit():
                out.append(F(ix, "PLAYSTYLE_CLASS_ROLE", f"PhantomPlaystyles.xml:{pname}:class:{tok}", path, line0, f"playstyle '{pname}': classIds token '{tok}' is not a number (ignored by the loader)"))
                continue
            cid = int(tok)
            cids.append(cid)
            if cid not in w.classes:
                out.append(F(ix, "PLAYSTYLE_CLASS_ROLE", f"PhantomPlaystyles.xml:{pname}:class:{cid}", path, line0, f"playstyle '{pname}': class id {cid} is not a PlayerClass id, nobody resolves to it"))
            role = attrs.get("role", "").strip().upper() or None
            if (cid, role) in claimed:
                out.append(F(ix, "PLAYSTYLE_CLASS_ROLE", f"PhantomPlaystyles.xml:{pname}:dup:{cid}", path, line0, f"playstyle '{pname}': class {cid} (role {role or 'any'}) already claimed by '{claimed[(cid, role)]}', this one is ignored"))
            claimed.setdefault((cid, role), pname)
        role = attrs.get("role", "").strip().upper()
        if role and role not in w.roles:
            out.append(F(ix, "PLAYSTYLE_CLASS_ROLE", f"PhantomPlaystyles.xml:{pname}:role:{role}", path, line0, f"playstyle '{pname}': role '{role}' is not a PartyRole ({sorted(w.roles)}), the playstyle is never picked"))
        body_off = m.start(2)
        for sm in re.finditer(r"<skill\b([^>]*?)/?>", m.group(2) or ""):
            pos = body_off + sm.start()
            if any(a <= pos < b for a, b in dead):
                continue
            sa = dict(re.findall(r"([\w:]+)\s*=\s*\"([^\"]*)\"", sm.group(1)))
            if not sa.get("id", "").isdigit():
                continue
            sid, line = int(sa["id"]), line_of(text, pos)
            key = f"PhantomPlaystyles.xml:{pname}:{sid}"
            sk = ix.skills.get(sid)
            if sk is None:
                out.append(F(ix, "PLAYSTYLE_SKILL_MISSING", key, path, line, f"playstyle '{pname}': skill id {sid} ('{sa.get('name', '')}') does not exist"))
                continue
            if "name" in sa and not agree(sa["name"], sk["name"]):
                out.append(F(ix, "PLAYSTYLE_NAME_MISMATCH", key, path, line, f"playstyle '{pname}': skill {sid} is '{sk['name']}' but the entry says '{sa['name']}'"))
            if int(sa.get("minLevel", 1)) > int(sa.get("maxLevel", 100)):
                out.append(F(ix, "PLAYSTYLE_CLASS_ROLE", key + ":window", path, line, f"playstyle '{pname}': skill {sid} minLevel {sa['minLevel']} > maxLevel {sa['maxLevel']}, never applies"))
            known = [c for c in cids if c in w.learn]
            if known and not any(sid in w.learn[c] for c in known):
                out.append(F(ix, "PLAYSTYLE_UNLEARNABLE", key, path, line, f"playstyle '{pname}': no class of {cids} learns skill {sid} ('{sk['name']}') in its skill tree chain, the entry is dead"))


# ---------------------------------------------------------------------------------------------------------------- buff lists
def bufflists(ix, w, out):
    p = ix.data / "SchemeBufferSkills.xml"
    raw = read(p)
    text = blank(raw)  # same offsets: categories found outside comments, buff tags read with their trailing name comments (tags() skips commented spans itself)
    cats = {}
    for m in re.finditer(r"<category\b([^>]*)>(.*?)</category>", text, re.S):
        cat = dict(re.findall(r"(\w+)=\"([^\"]*)\"", m.group(1))).get("type", "")
        for attrs, line, comment in tags(raw[m.start(2):m.end(2)], "buff"):
            line += line_of(text, m.start(2)) - 1
            sid, lvl = int(attrs["id"]), int(attrs["level"])
            key = f"SchemeBufferSkills.xml:{cat}:{sid}"
            sk = ix.skills.get(sid)
            if sk is None or not ix.skill_exists(sid, lvl) and ix.skill_exists(sid, lvl) is not None:
                out.append(F(ix, "BUFFLIST_SKILL_MISSING", key, p, line, f"{cat}: skill {sid} level {lvl} does not exist" + (f" (skill has {sk['levels']} levels)" if sk else "")))
            elif comment and not agree(comment, sk["name"]):
                out.append(F(ix, "BUFFLIST_NAME_MISMATCH", key, p, line, f"{cat}: id {sid} is '{sk['name']}' but the comment says '{comment}'"))
            if (cat, sid) in cats:
                out.append(F(ix, "BUFFLIST_DUPLICATE", key + ":dup", p, line, f"{cat}: skill {sid} already listed at line {cats[(cat, sid)]}, this row replaces it"))
            cats.setdefault((cat, sid), line)
    p = ix.data / "SellBuffData.xml"
    for attrs, line, comment in tags(read(p), "skill"):
        sid = int(attrs["id"])
        sk = ix.skills.get(sid)
        if sk is None:
            out.append(F(ix, "BUFFLIST_SKILL_MISSING", f"SellBuffData.xml:{sid}", p, line, f"skill {sid} does not exist"))
        elif comment and not agree(comment, sk["name"]):
            out.append(F(ix, "BUFFLIST_NAME_MISMATCH", f"SellBuffData.xml:{sid}", p, line, f"id {sid} is '{sk['name']}' but the comment says '{comment}'"))


# ---------------------------------------------------------------------------------------------------------------- fake players, routes, clans
def fake_players(ix, w, out):
    p = ix.data / "FakePlayerBehavior.xml"
    text = read(p)
    profiles = {}
    for attrs, line, _ in tags(text, "profile"):
        n = attrs.get("name", "")
        if n in profiles:
            out.append(F(ix, "FPB_REF", f"FakePlayerBehavior.xml:profile:{n}:dup", p, line, f"profile '{n}' already defined at line {profiles[n]}: the later one replaces it"))
        profiles.setdefault(n, line)
    default = next((a.get("profile") for a, _, _ in tags(text, "default")), None)
    routes = {f.stem for f in (ix.game / "dist/game/data/routes").glob("*.xml")} if (ix.game / "dist/game/data/routes").is_dir() else set()
    for attrs, line, _ in tags(text, "population"):
        pn = attrs.get("name", "unnamed")
        prof = attrs.get("profile", default)
        if prof is None or prof not in profiles:
            out.append(F(ix, "FPB_REF", f"FakePlayerBehavior.xml:pop:{pn}:profile", p, line, f"population '{pn}': profile '{prof}' is not defined, its bots get no behaviour"))
        if "race" in attrs and attrs["race"].upper() not in w.races:
            out.append(F(ix, "FPB_REF", f"FakePlayerBehavior.xml:pop:{pn}:race", p, line, f"population '{pn}': race '{attrs['race']}' is not a Race"))
        if "store" in attrs and attrs["store"].strip().upper() not in ("SELL", "BUY", "PACKAGE", "CRAFT", "MANUFACTURE", "AASELL", "AABUY"):
            out.append(F(ix, "FPB_REF", f"FakePlayerBehavior.xml:pop:{pn}:store", p, line, f"population '{pn}': store '{attrs['store']}' unsupported, runs with no store"))
        if attrs.get("route") and attrs["route"] not in routes:
            out.append(F(ix, "FPB_REF", f"FakePlayerBehavior.xml:pop:{pn}:route", p, line, f"population '{pn}': route '{attrs['route']}' has no data/routes file"))


def routes(ix, w, out):
    p = ix.data / "Routes.xml"
    text = blank(read(p))
    seen = {}
    for m in re.finditer(r"<route\b([^>]*)>(.*?)</route>", text, re.S):
        rname = dict(re.findall(r"(\w+)=\"([^\"]*)\"", m.group(1))).get("name", "")
        for attrs, line, _ in tags(m.group(2), "target"):
            line += line_of(text, m.start(2)) - 1
            nid = int(attrs["id"])
            loc = (int(attrs["spawnX"]), int(attrs["spawnY"]), int(attrs["spawnZ"]))
            key = f"Routes.xml:{rname}:{nid}"
            if nid not in ix.npcs:
                out.append(F(ix, "ROUTE_TARGET", key, p, line, f"route {rname}: npc {nid} does not exist, the target is skipped"))
            elif (nid,) + loc not in w.fixed:
                out.append(F(ix, "ROUTE_TARGET", key, p, line, f"route {rname}: npc {nid} ({ix.npcs[nid]['name']}) has no enabled spawn at {loc}, the route never attaches"))
            if (nid,) + loc in seen and seen[(nid,) + loc] != rname:
                out.append(F(ix, "ROUTE_TARGET", key + ":dup", p, line, f"route {rname}: npc {nid} at {loc} is also the target of route {seen[(nid,) + loc]}; only one wins"))
            seen.setdefault((nid,) + loc, rname)


def bot_clans(ix, w, out):
    p = ix.data / "BotClans.xml"
    text = blank(read(p))
    st = next(iter(tags(text, "settings")), ({}, 0, None))[0]
    pledge, ally = st.get("pledgeCrestFile", "pledge_16x12.dds"), st.get("allyCrestFile", "ally_8x12.dds")
    keys, member_of = {}, {}
    for a, line, _ in tags(text, "clan"):
        k = a.get("key", "")
        if k in keys:
            out.append(F(ix, "BOTCLAN_REF", f"BotClans.xml:{k}:dup", p, line, f"clan key {k} defined twice, the second is skipped"))
        keys.setdefault(k, line)
        if not (ix.data / "crests" / a.get("crestSet", k) / pledge).is_file():
            out.append(F(ix, "BOTCLAN_REF", f"BotClans.xml:{k}:crest", p, line, f"clan {k}: data/crests/{a.get('crestSet', k)}/{pledge} is missing, the clan has no crest"))
        if len(a.get("name", "")) > 16:
            out.append(F(ix, "BOTCLAN_REF", f"BotClans.xml:{k}:name", p, line, f"clan name '{a['name']}' is over 16 characters"))
    for m in re.finditer(r"<alliance\b([^>]*)>(.*?)</alliance>", text, re.S):
        a = dict(re.findall(r"(\w+)=\"([^\"]*)\"", m.group(1)))
        line = line_of(text, m.start())
        leader = a.get("leader", "")
        if leader not in keys:
            out.append(F(ix, "BOTCLAN_REF", f"BotClans.xml:ally:{a.get('name')}:leader", p, line, f"alliance {a.get('name')}: leader {leader} is not a clan"))
        if not (ix.data / "crests" / a.get("crestSet", leader) / ally).is_file():
            out.append(F(ix, "BOTCLAN_REF", f"BotClans.xml:ally:{a.get('name')}:crest", p, line, f"alliance {a.get('name')}: data/crests/{a.get('crestSet', leader)}/{ally} is missing, the ally has no crest"))
        for mem, mline, _ in tags(m.group(2), "member"):
            k = mem.get("clan", "")
            if k not in keys:
                out.append(F(ix, "BOTCLAN_REF", f"BotClans.xml:ally:{a.get('name')}:{k}", p, line + mline - 1, f"alliance {a.get('name')}: member {k} is not a clan"))
            if k in member_of or k == leader and leader in member_of:
                out.append(F(ix, "BOTCLAN_REF", f"BotClans.xml:ally:{a.get('name')}:{k}:twice", p, line + mline - 1, f"clan {k} is already in alliance {member_of[k]}"))
            member_of.setdefault(k, a.get("name"))
        member_of.setdefault(leader, a.get("name"))


# ---------------------------------------------------------------------------------------------------------------- module tables
def tsv_rows(path):
    with open(path, encoding="utf-8", errors="replace", newline="") as fh:
        for n, row in enumerate(csv.DictReader(fh, delimiter="\t"), 2):
            yield n, row


def gear_ranks(ix, w, out):
    p = ix.game / MODULE / "armor_ranks.tsv"
    roles = {"HEAVY", "TANK", "LIGHT", "BOW", "MAGE", "HEALER"}  # GearRules.java:42 Role
    for n, raw in enumerate(read(p).splitlines(), 1):
        line, _, note = raw.partition("#")
        part = line.split()
        if not line.strip():
            continue
        key = f"armor_ranks.tsv:{' '.join(part[:3])}"
        if len(part) < 5 or part[0] not in roles or part[1][:1] not in "DCBAS" or not part[2].isdigit() or not all(re.fullmatch(r"[+-]?\d+", v) for v in part[3:]):  # GearRules.java:145-150 Integer.parseInt every column from 3 on
            out.append(F(ix, "GEAR_RANK_ITEM", key, p, n, "line does not read (role grade chestId score score...), it is skipped silently"))
            continue
        cid = int(part[2])
        it = ix.items.get(cid)
        if it is None:
            out.append(F(ix, "GEAR_RANK_ITEM", key, p, n, f"chest id {cid} does not exist"))
            continue
        if it["sets"].get("bodypart") not in ("chest", "fullarmor", "onepiece"):
            out.append(F(ix, "GEAR_RANK_ITEM", key, p, n, f"item {cid} '{it['name']}' has bodypart {it['sets'].get('bodypart')}, not a chest"))
        # rank_sets.py:83-89 lists a grade's own sets and the previous grade's (tagged [D] / [NG]) in the same grade block.
        grade = it["sets"].get("crystal_type", "NONE")
        if grade not in (part[1][:1], PREV_GRADE[part[1][:1]]):
            out.append(F(ix, "GEAR_RANK_ITEM", key, p, n, f"item {cid} '{it['name']}' is grade {grade}, row says {part[1]} (only that grade or the one below belongs there)"))
        if cid not in w.set_chests:
            out.append(F(ix, "GEAR_RANK_ITEM", key + ":set", p, n, f"item {cid} '{it['name']}' starts no armor set (data/stats/armorsets): no set pieces are ranked with it"))
        if note.strip() and not agree(note.replace("*", "").split("->")[0], it["name"]):
            out.append(F(ix, "GEAR_RANK_ITEM", key + ":name", p, n, f"item {cid} is '{it['name']}' but the note says '{note.strip()}'"))


def recipe_goals(ix, w, out, towns):
    p = ix.game / MODULE / "recipe_goals.tsv"
    for n, raw in enumerate(read(p).splitlines(), 1):
        line, _, note = raw.partition("#")
        part = line.split()
        if len(part) < 4 or not part[0].isdigit():
            continue
        rid, grade, town = int(part[0]), part[1], part[3]
        key = f"recipe_goals.tsv:{rid}"
        if rid not in w.recipe_items:
            out.append(F(ix, "RECIPE_GOAL", key, p, n, f"item {rid} is not a recipeId in Recipes.xml (bots never craft it)"))
            continue
        if town not in towns:
            out.append(F(ix, "RECIPE_GOAL", key + ":town", p, n, f"town '{town}' is not in zones.xml"))
        prod = ix.items.get(w.recipe_items[rid])
        if prod and prod["sets"].get("crystal_type") and prod["sets"]["crystal_type"] != grade:
            out.append(F(ix, "RECIPE_GOAL", key + ":grade", p, n, f"recipe {rid} makes {prod['name']} (grade {prod['sets']['crystal_type']}) but the goal says grade {grade}"))
        it = ix.items.get(rid)
        if it and note.strip() and not agree(note.split("->")[0].replace("Recipe:", ""), it["name"]):
            out.append(F(ix, "RECIPE_GOAL", key + ":name", p, n, f"item {rid} is '{it['name']}' but the note says '{note.strip()}'"))


QUEST_COLS = {"npc_id": "npc", "monster_ids": "npc", "item_id": "item", "gives": "item", "takes": "item", "reward_items": "item", "equip_item": "item", "mark_items": "item", "class_id": "class", "from_class_id": "class"}


def quest_tsv(ix, w, out):
    d = ix.game / MODULE / "fight"
    for f in sorted(d.glob("*.tsv")):
        if f.name == "siege_waves.tsv":
            continue
        for n, row in tsv_rows(f):
            if f.name == "clan_quest_hunts.tsv":
                cols = {"ground": re.findall(r"(\d+)=\d+", row.get("ground", ""))}
                kinds = {"ground": "npc"}
            else:
                cols = {c: row.get(c, "") for c in QUEST_COLS}
                kinds = QUEST_COLS
                cols["requires"] = re.findall(r"has (\d+)", row.get("requires", ""))
                kinds = dict(kinds, requires="item")
                cols["ground"] = re.findall(r"(\d+)=\d+", row.get("ground", ""))
                kinds["ground"] = "npc"
            for col, val in cols.items():
                kind = kinds[col]
                if isinstance(val, str):
                    toks = [t for t in re.split(r"[;,]", val) if t.strip()]
                    vals = [int(t.split(":")[0]) for t in toks if re.match(r"-?\d+", t.strip())]
                else:
                    vals = [int(v) for v in val]
                for v in vals:
                    v = abs(v)
                    bad = (v not in ix.npcs) if kind == "npc" else (v not in ix.items) if kind == "item" else (v not in w.classes)
                    if bad and v > 0:
                        who = row.get("quest_name") or row.get("class") or row.get("hunt", "")
                        out.append(F(ix, "QUEST_TSV_ID", f"{f.name}:{row.get('quest_id', '')}:{col}:{v}", f, n, f"{who} ({row.get('quest_id', '')}): {col} {kind} id {v} does not exist"))
    f = d / "siege_waves.tsv"
    doors = {int(x) for x in re.findall(r'<door id="(\d+)"', read(ix.data / "Doors.xml"))}
    for n, row in tsv_rows(f):
        v = int(row["npc_id"])
        door = float(row["door_hp"]) > 0  # a door row: npc_id is a Doors.xml door id
        if (v not in doors) if door else (v not in ix.npcs):
            out.append(F(ix, "QUEST_TSV_ID", f"siege_waves.tsv:{row['castle_id']}:{row['wave']}:{v}", f, n, f"{row['castle']} wave {row['wave']}: {'door' if door else 'npc'} {v} does not exist"))


def zones(ix, w, out):
    base = ix.game / MODULE
    p = base / "zones.xml"
    text = read(p)
    towns = {a.get("name") for a, _, _ in tags(text, "town")}
    for tag in ("gatekeeper", "grocer", "smith", "master", "trainer", "shop", "newbieGuide", "priest", "dawnPriest", "entrance", "monster"):
        for a, line, _ in tags(text, tag):
            nid = int(a["npcId"])
            key = f"zones.xml:{tag}:{nid}:{a.get('x', '')}"
            if nid not in ix.npcs:
                out.append(F(ix, "ZONES_REF", key, p, line, f"{tag} npc {nid} does not exist"))
                continue
            if tag == "monster":
                if nid not in w.spawned:
                    out.append(F(ix, "ZONES_NO_SPAWN", f"zones.xml:monster:{nid}", p, line, f"zone monster {nid} ({ix.npcs[nid]['name']}) is spawned by no enabled spawn file"))
            elif "x" in a and (nid, int(a["x"]), int(a["y"]), int(a["z"])) not in w.fixed:
                out.append(F(ix, "ZONES_NO_SPAWN", key, p, line, f"{tag} {nid} ({ix.npcs[nid]['name']}) has no enabled spawn at {a['x']},{a['y']},{a['z']}"))
            if tag == "master" and a.get("script") and a["script"] not in ix.script_classes:
                out.append(F(ix, "ZONES_REF", key + ":script", p, line, f"master script {a['script']} does not exist"))
            if tag == "trainer":
                for c in a.get("classes", "").split(","):
                    if c.strip().isdigit() and int(c) not in w.classes:
                        out.append(F(ix, "ZONES_REF", key + f":class:{c}", p, line, f"trainer {nid}: class id {c} invalid"))
    for tag in ("route", "teleport", "priest", "dawnPriest"):
        for a, line, _ in tags(text, tag):
            if a.get("town") and a["town"] not in towns:
                out.append(F(ix, "ZONES_REF", f"zones.xml:{tag}:{a['town']}:{line}", p, line, f"{tag} names town '{a['town']}' which zones.xml does not define"))
    q = base / "quests.xml"
    qt = read(q)
    for tag, attr in (("coupon", "item"), ("weapon", "item"), ("step", "item"), ("reward", "item"), ("pay", "item"), ("quest", "npc"), ("from", "npc")):
        for a, line, _ in tags(qt, tag):
            if attr not in a:
                continue
            v = int(a[attr])
            table = ix.items if attr == "item" else ix.npcs
            if v not in table:
                out.append(F(ix, "ZONES_REF", f"quests.xml:{tag}:{attr}:{v}", q, line, f"{tag} {attr} id {v} does not exist"))
    qp = base / "quest_places.xml"
    zone_names = {a.get("name") for a, _, _ in tags(text, "zone")}
    for tag in ("giver", "hunt"):
        for a, line, _ in tags(read(qp), tag):
            v = int(a["npc"])
            if v not in ix.npcs:
                out.append(F(ix, "ZONES_REF", f"quest_places.xml:{tag}:{v}", qp, line, f"{tag} npc {v} does not exist"))
            if tag == "giver" and a["town"] not in towns:
                out.append(F(ix, "ZONES_REF", f"quest_places.xml:giver:{a['quest']}:town", qp, line, f"giver town '{a['town']}' unknown"))
            if tag == "hunt" and a["zone"] not in zone_names:
                out.append(F(ix, "ZONES_REF", f"quest_places.xml:hunt:{a['zone']}", qp, line, f"hunt zone '{a['zone']}' is not in zones.xml"))
    tw = base / "town_walks.xml"
    twt = read(tw)
    for m in re.finditer(r"<town\b[^>]*name=\"([^\"]*)\"", twt):
        if m.group(1) not in towns:
            out.append(F(ix, "ZONES_REF", f"town_walks.xml:{m.group(1)}", tw, line_of(twt, m.start()), f"walk town '{m.group(1)}' is not in zones.xml"))
    for a, line, _ in tags(twt, "walk"):
        for v in ints(a.get("npcs", "")):
            if v not in ix.npcs:
                out.append(F(ix, "ZONES_REF", f"town_walks.xml:{v}", tw, line, f"walk npc {v} does not exist"))
    return towns


def populations(ix, w, out):
    p = ix.data / "PhantomPopulations.xml"
    text = read(p)
    dead = spans(text)
    for m in re.finditer(r"<population\b([^>]*?)(/>|>(.*?)</population>)", text, re.S):
        if any(a <= m.start() < b for a, b in dead):
            continue
        a = dict(re.findall(r"(\w+)=\"([^\"]*)\"", m.group(1)))
        pts = [(int(x), int(y)) for x, y in re.findall(r"<point x=\"(-?\d+)\" y=\"(-?\d+)\"", m.group(3) or "")]
        cx, cy, r = int(a["x"]), int(a["y"]), int(a["radius"])
        if len(pts) >= 3:
            box = (min(q[0] for q in pts), max(q[0] for q in pts), min(q[1] for q in pts), max(q[1] for q in pts))
        else:
            box = (cx - r, cx + r, cy - r, cy + r)
        if not any(t[0] <= box[1] and t[1] >= box[0] and t[2] <= box[3] and t[3] >= box[2] for t in w.territories):
            out.append(F(ix, "POPULATION_NO_MONSTER", f"PhantomPopulations.xml:{a['name']}:{cx},{cy}", p, line_of(text, m.start()), f"population '{a['name']}' ({cx},{cy} r{r}): no enabled monster spawn overlaps its area"))


# ---------------------------------------------------------------------------------------------------------------- java constants
JAVA_DIRS = (("java/org/l2jmobius/gameserver/livingpop", None), ("java/org/l2jmobius/gameserver/managers", re.compile(r"(Phantom|FakePlayer|BotClan)")))
CONST = re.compile(r"(?:static\s+final|final)\s+(?:int|long)\s+([A-Z][A-Z0-9_]*)\s*=\s*(\d{2,})L?\s*;[ \t]*(?://\s*(.*))?")
ARRAY_CONST = re.compile(r"(?:static\s+final|final)\s+(?:int|long)\s*\[\]\s+([A-Z][A-Z0-9_]*)\s*=\s*\{([^}]*)\}")
SKILL_USE = re.compile(r"\b(getSkill|getKnownSkill|isAffectedBySkill|getSkillLevel|stopSkillEffects|SkillHolder|SkillData)\b")
ITEM_USE = re.compile(r"\b(getItemByItemId|destroyItemByItemId|getInventoryItemCount|getItemsByItemId|ItemData|giveItems|takeItems|getQuestItemsCount)\b")
NPC_USE = re.compile(r"\b(NpcData|addSpawn)\b")
LITERAL = re.compile(r"\b(getSkill|getKnownSkill|isAffectedBySkill|getItemByItemId|destroyItemByItemId|getInventoryItemCount)\(\s*(\d{3,5})\b|\b(ItemData|NpcData)\.getInstance\(\)\.getTemplate\(\s*(\d{3,6})\s*\)")


def java_consts(ix, w, out):
    tables = {"skill": ix.skills, "npc": ix.npcs, "item": ix.items}
    for root, only in JAVA_DIRS:
        for f in sorted((ix.game / root).glob("*.java")):
            if only and not only.match(f.stem):
                continue
            raw = read(f)
            src = strip_comments(raw)
            lines = src.splitlines()
            found = [(m.start(), m.group(1), int(m.group(2)), m.group(3)) for m in CONST.finditer(raw)]
            found += [(m.start(), m.group(1), int(v), None) for m in ARRAY_CONST.finditer(raw) for v in re.findall(r"\b(\d{2,})L?\b", m.group(2))]
            for pos, name, val, cmt in found:
                if re.search(r"(COUNT|_MS|MP|LEVEL|PERCENT|GAP|MINUTES|SECONDS|RANGE|SIZE|MAX|MIN|LIMIT|DELAY|CHANCE|TOP_|RADIUS|EVERY)", name):
                    continue
                uses = [ln for ln in lines if re.search(r"\b%s\b" % name, ln) and not CONST.search(ln) and not ARRAY_CONST.search(ln)]
                kinds = {k for k, rx in (("skill", SKILL_USE), ("item", ITEM_USE), ("npc", NPC_USE)) if any(rx.search(ln) for ln in uses)}
                if len(kinds) != 1:  # unused, or used for more than one thing: only an id-shaped name decides
                    kinds = set() if not re.search(r"(_ID|_ITEM|_SKILL|^ADENA|^LURE)$", name) else {"skill"} if "SKILL" in name else {"npc"} if "NPC" in name else {"item"} if re.search(r"(ITEM|SCROLL|POTION|ROD|CRYSTAL|ADENA|LURE|ESCAPE)", name) else set()
                if len(kinds) != 1:
                    continue
                kind = kinds.pop()
                table = tables[kind]
                line = line_of(raw, pos)
                key = f"{f.name}:{name}"
                if val not in table:
                    out.append(F(ix, "JAVA_ID_CONST", key, f, line, f"{name} = {val} is not a {kind} in the datapack"))
                elif cmt and len(cmt.split()) <= 4 and ".java" not in cmt and not agree(re.sub(r"\(.*?\)", "", cmt).split(" - ")[0].split(";")[0], table[val]["name"]) and not agree(cmt, table[val]["name"]):
                    out.append(F(ix, "JAVA_ID_CONST", key + ":name", f, line, f"{name} = {val} is {kind} '{table[val]['name']}' but its comment says '{cmt.strip()}'"))
            for m in LITERAL.finditer(src):
                fn, num, cls, num2 = m.groups()
                kind = ("skill" if "kill" in fn else "item") if fn else ("item" if cls == "ItemData" else "npc")
                val = int(num or num2)
                if val not in tables[kind]:
                    out.append(F(ix, "JAVA_ID_CONST", f"{f.name}:{kind}:{val}", f, line_of(src, m.start()), f"literal {kind} id {val} is not in the datapack"))


def scan(ix):
    w = World(ix)
    w.set_chests = set()
    for f in sorted((ix.data / "stats" / "armorsets").rglob("*.xml")):
        for e in ET.fromstring(read(f)).iter("set"):
            c = e.find("chest")
            if c is not None:
                w.set_chests.add(int(c.get("id")))
    out = []
    playstyles(ix, w, out)
    bufflists(ix, w, out)
    fake_players(ix, w, out)
    routes(ix, w, out)
    bot_clans(ix, w, out)
    gear_ranks(ix, w, out)
    quest_tsv(ix, w, out)
    towns = zones(ix, w, out)
    recipe_goals(ix, w, out, towns)
    populations(ix, w, out)
    java_consts(ix, w, out)
    return out
