"""Spawns and teleport destinations: spawn XML, raid/grand boss tables, spawn territories, peace/water zones, geodata, teleporters.

Every check names the Java that makes it a bug (path:line, relative to java/org/l2jmobius/gameserver/). Nothing here fixes data.
"""

import importlib.util
import re
import xml.etree.ElementTree as ET
from collections import defaultdict

from index import read

AREA = "spawns"

SPAWN_DATA = "data/xml/SpawnData.java"
SPAWN = "model/spawns/Spawn.java"
INTERACT = 230  # Npc.INTERACTION_DISTANCE (250) less a margin for the player's own position
NEAR_XY = 224  # how far a player can stand from an NPC behind a counter and still reach it
CHECKS = {
    "SPAWN_NPC_MISSING": f"spawn <npc id> with no template: {SPAWN_DATA}:164 logs 'non-existing NPC' and returns false, nothing spawns",
    "SPAWN_TYPE_SKIPPED": f"spawn of a RaidBoss/SiegeGuard type NPC: {SPAWN_DATA}:176 skips it, the entry is dead data (raid bosses spawn from raidboss_spawnlist, RaidBossSpawnManager.java:86)",
    "SPAWN_NO_LOCATION": f"<npc> with no x/y and a zone no territory defines: {SPAWN_DATA}:563 needs coordinates or a zone, and {SPAWN}:515 'doesn't have spawn location' when the territory is null; also a territory element placed after its npcs ({SPAWN_DATA}:764 looks it up when the npc is read)",
    "TERRITORY_INVALID": f"<territory> with the wrong node count for its shape (Cuboid 2, NPoly 3+, Cylinder 1 and rad>0) or an unknown shape: {SPAWN_DATA}:376-422 logs a warning and never registers it",
    "SPAWN_DUPLICATE": f"same NPC id twice within {{r}} units from two <npc> entries: each entry runs its own init ({SPAWN_DATA}:628, so both spawn) while SpawnTable's set (data/SpawnTable.java:88, Location.equals/hashCode) collapses equal ones",
    "SPAWN_IN_PEACE": "a monster-class spawn point inside a PeaceZone while config/NPC.ini AltMobAgroInPeaceZone is False (default True, config/NpcConfig.java:87): PeaceZone.java:50 sets ZoneId.PEACE and AttackableAI.java:329 then stops monsters aggroing players in PEACE+NO_PVP, so it never fights the town; with True nothing happens and the check stays quiet",
    "SPAWN_NO_FLOOR": f"spawn point (or raid table row) with no geodata floor within 300 of its z: {SPAWN}:550-554 only snaps a monster to the geodata when closer than that and never moves other NPCs. Monsters: skipped when the geodata floor they would snap to is itself inside a water zone (the region-wide 'sea' boxes in zones/water.xml reach up under dry land, so a spawn just under a box top over a higher floor is underground and is still checked; {SPAWN}:550 skips by the spawn point alone). Other NPCs: reported only when no geodata floor (any layer, cells within {NEAR_XY} units in 16-unit steps) lies within {INTERACT} units in 3D, because shopkeepers and warehouse keepers stand behind counters over a roof cell and a player only needs to be within 250 in 3D to talk (model/actor/Npc.java:148 INTERACTION_DISTANCE, :570 isInsideRadius3D in canInteract). Flying NPCs are skipped",
    "SPAWN_Z_SNAP_SQUARED": f"{SPAWN}:554 compares calculateDistance(..., includeZ=true, squared=true) (util/LocationUtil.java:146-149 returns x^2+y^2+z^2) with 300, so the 300 limit the comment at :552 states is really 17.3 units",
    "BOSS_TABLE_BAD_NPC": "raidboss_spawnlist row whose NPC is missing or not a RaidBoss class (RaidBossSpawnManager.java:90 new Spawn, :129 (RaidBoss) cast), or grandboss_data row with no NPC (GrandBossManager.java:95 getTemplate(bossId).getName() NullPointerException)",
    "BOSS_TABLE_DUPLICATE": "same boss_id twice in one INSERT IGNORE of a table whose primary key is boss_id (sql/game/raidboss_spawnlist.sql:1-14): the second row is silently dropped",
    "BOSS_DOUBLE_SPAWN": f"NPC id in raidboss_spawnlist/grandboss_data and also in a spawn XML whose type {SPAWN_DATA}:176 lets through (GrandBoss): the table path and the XML spawn both create it",
    "TELEPORT_FEE_ITEM_MISSING": "teleport location whose feeId has no item: model/teleporter/TeleportHolder.java:234 destroyItemByItemId finds nothing (Player.java:3649-3658), so the teleport is refused for everyone",
    "TELEPORT_NPC_MISSING": "teleporter list for an NPC id with no template: data/xml/TeleporterData.java:117 registers it by id and only a Teleporter NPC of that id ever reads it (Teleporter.java:67)",
    "TELEPORT_LIST_OVERRIDDEN": "same (npc id, list name) in two stock files: data/xml/TeleporterData.java:143-156 putAll replaces the earlier list silently, the file read last wins",
    "TELEPORT_SAME_COORDS_NAMES": "two named locations of one teleport list with identical x/y/z but different names: TeleportHolder.java:151 shows every location of the list as a button, :247 teleports to its coordinates, so two buttons go to one place",
    "TELEPORT_NO_FLOOR": "teleport destination whose nearest geodata floor is 300+ from its z: Creature.java:805 replaces z with GeoEngine.getHeight (nearest layer), so the character lands on a different level than the data says",
}
CHECKS["SPAWN_DUPLICATE"] = CHECKS["SPAWN_DUPLICATE"].format(r=10)

REVIEWED = {}

GEO_LIMIT = 300  # Spawn.java:552 comment
DUP_RADIUS = 10  # shortcut: heuristic radius for "almost the same spot" (no Java decides it), raise to see looser stacking
SNAP_SQUARED = 300
RAID_SQL = "dist/db_installer/sql/game/raidboss_spawnlist.sql"
GRAND_SQL = "dist/db_installer/sql/game/grandboss_data.sql"

_bz = None


def _geo(ix, x, y):
    """(block kind, [layer heights]) or None, read by the existing tools/build_living_zones.py geo_layers (GeoEngine's Region/Block classes)."""
    global _bz
    if _bz is None:
        spec = importlib.util.spec_from_file_location("build_living_zones", ix.game / "tools" / "build_living_zones.py")
        _bz = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(_bz)
    if _bz.DATA != str(ix.data):
        _bz.DATA = str(ix.data)
        _bz._geo_regions.clear()
    return _bz.geo_layers(x, y)


def _floor(ix, x, y, z):
    """(distance from z to the floor GeoEngine.getHeight would answer, that floor's z); None when there is no geodata file; distance inf (floor z itself) when the point is under every layer."""
    found = _geo(ix, x, y)
    if found is None:
        return None
    kind, layers = found
    best = min(layers, key=lambda h: abs(h - z))
    if kind == 2 and best - z > 1000:  # MultilayerBlock.getNearestZ: falls back to the next lower layer, worldZ itself when none
        lower = [h for h in layers if h <= z]
        return (abs(max(lower) - z), max(lower)) if lower else (float("inf"), z)
    return abs(best - z), best


def _floor_distance(ix, x, y, z):
    f = _floor(ix, x, y, z)
    return None if f is None else f[0]


def _floor_near(ix, x, y, z):
    """Smallest 3D distance from (x,y,z) to any layer of any cell within NEAR_XY (16-unit steps); None when there is no geodata file."""
    best = None
    for dx in range(-NEAR_XY, NEAR_XY + 1, 16):
        for dy in range(-NEAR_XY, NEAR_XY + 1, 16):
            if dx * dx + dy * dy > NEAR_XY * NEAR_XY:
                continue
            found = _geo(ix, x + dx, y + dy)
            if found is None:
                return None
            for h in found[1]:
                d = (dx * dx + dy * dy + (h - z) ** 2) ** 0.5
                best = d if best is None else min(best, d)
    return best


def _classes(ix):
    """instance class name -> parent class name, from model/actor/instance/*.java ('class X extends Y')."""
    out = {}
    for f in (ix.java / "org" / "l2jmobius" / "gameserver" / "model" / "actor" / "instance").glob("*.java"):
        m = re.search(r"\bclass\s+(\w+)\s+extends\s+(\w+)", read(f))
        if m:
            out[m.group(1)] = m.group(2)
    return out


def _is_a(classes, name, ancestor):
    while name:
        if name == ancestor:
            return True
        name = classes.get(name)
    return False


def _npcs(ix):
    """id -> {name, type, flying, file}: top-level <npc> only (nested <npc> in minion lists are not templates). NpcData:84-90 reads stats/npcs and stats/npcs/custom."""
    out = {}
    files = sorted((ix.data / "stats" / "npcs").glob("*.xml")) + sorted((ix.data / "stats" / "npcs" / "custom").rglob("*.xml"))
    for f in files:
        try:
            root = ET.fromstring(read(f))
        except ET.ParseError:
            continue
        for e in root.findall("npc"):
            if e.get("id") is None:
                continue
            status = e.find("status")
            out[int(e.get("id"))] = {"name": e.get("name", ""), "type": e.get("type", "Folk"), "flying": status is not None and status.get("flying") == "true", "file": f}
    return out


def _elements(text, root, tag):
    """(element, line) for every <tag> in document order; line 0 when the start tags do not match the parsed elements."""
    starts = [text.count("\n", 0, m.start()) + 1 for m in re.finditer(rf"<{tag}[\s>/]", text)]
    elems = list(root.iter(tag))
    return list(zip(elems, starts)) if len(starts) == len(elems) else [(e, 0) for e in elems]


def _int(v, default=None):
    try:
        return int(v)
    except (TypeError, ValueError):
        return default


def _load_zones(ix, kinds):
    """[(name, kind, shape, nodes, minZ, maxZ, rad)] of the given zone types from data/zones/*.xml (ZoneManager.java:480, not recursive; lists with enabled=false skipped)."""
    out = []
    for f in sorted((ix.data / "zones").glob("*.xml")):
        try:
            root = ET.fromstring(read(f))
        except ET.ParseError:
            continue
        if root.get("enabled") is not None and root.get("enabled").lower() != "true":  # ZoneManager.java:194-196 Boolean.parseBoolean
            continue
        for z in root.findall("zone"):
            if z.get("type") in kinds:
                nodes = [(_int(n.get("X")), _int(n.get("Y"))) for n in z.findall("node")]
                out.append((z.get("name") or z.get("id"), z.get("type"), z.get("shape"), nodes, _int(z.get("minZ")), _int(z.get("maxZ")), _int(z.get("rad"), 0)))
    return out


def _inside(zone, x, y, z):
    """ZoneNPoly/ZoneCuboid/ZoneCylinder.isInsideZone: shape test plus minZ <= z <= maxZ (boundary cases may differ from java.awt by a unit)."""
    _name, _kind, shape, nodes, lo, hi, rad = zone
    if lo is None or hi is None or not lo <= z <= hi or not nodes:
        return False
    if shape == "Cuboid" and len(nodes) == 2:
        (x1, y1), (x2, y2) = nodes
        return min(x1, x2) <= x < max(x1, x2) and min(y1, y2) <= y < max(y1, y2)
    if shape == "Cylinder":
        return (nodes[0][0] - x) ** 2 + (nodes[0][1] - y) ** 2 <= rad ** 2
    if shape == "NPoly" and len(nodes) > 2:
        inside = False
        for i, (x1, y1) in enumerate(nodes):
            x2, y2 = nodes[(i + 1) % len(nodes)]
            if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
                inside = not inside
        return inside
    return False


def _territory_valid(shape, nodes, rad):
    """SpawnData.java:376-422: the node count and radius a shape needs."""
    if shape == "Cuboid":
        return len(nodes) == 2
    if shape == "NPoly":
        return len(nodes) > 2
    if shape == "Cylinder":
        return len(nodes) == 1 and rad > 0
    return False


def _read_spawns(ix):
    """(entries, territories_defined): every <npc> of every enabled spawn list (SpawnData.java:203) with its block context; territories_defined = names a spawn can use."""
    zone_names = {z[0] for z in _load_zones(ix, {"NpcSpawnTerritory"})}
    inline = defaultdict(set)  # territory name -> files that define it validly
    entries, bad_territories = [], []
    for f in sorted((ix.data / "spawns").rglob("*.xml")):
        text = read(f)
        try:
            root = ET.fromstring(text)
        except ET.ParseError:
            continue
        if (root.get("enabled") or "").lower() != "true":  # Boolean.parseBoolean
            continue
        lines = {id(e): ln for e, ln in _elements(text, root, "npc")}
        tlines = {id(e): ln for e, ln in _elements(text, root, "territory")}
        for block in root.findall("spawn"):
            zone = block.get("zone")
            seen = set()
            for c in block:
                if c.tag == "territory":
                    name = c.get("name") or zone
                    shape = c.get("shape", "NPoly")
                    nodes = [(_int(n.get("x")), _int(n.get("y"))) for n in c.findall("node")]
                    if _territory_valid(shape, nodes, _int(c.get("rad"), 0)):
                        inline[name].add(f)
                        seen.add(name)
                    else:
                        bad_territories.append((f, tlines.get(id(c), 0), name, shape, len(nodes)))
                elif c.tag == "npc":
                    entries.append({"file": f, "line": lines.get(id(c), 0), "id": _int(c.get("id")), "x": _int(c.get("x"), 0), "y": _int(c.get("y"), 0), "z": _int(c.get("z"), 0),
                                    "zone": zone, "seen": set(seen)})
    return entries, zone_names, inline, bad_territories


def _sql_rows(path):
    """(line, boss_id, x, y, z) of every uncommented value row '(id,x,y,z,...' in a boss table dump."""
    if not path.is_file():
        return []
    rows = []
    for n, line in enumerate(read(path).splitlines(), 1):
        m = re.match(r"\s*\((\d+),\s*(-?\d+),\s*(-?\d+),\s*(-?\d+)", line)
        if m:
            rows.append((n, *map(int, m.groups())))
    return rows


def _teleports(ix):
    """[(file, npc ids, list name, type, location attrs, line)] of data/teleporters/**/*.xml (TeleporterData.java:44 reads it recursively)."""
    out = []
    for f in sorted((ix.data / "teleporters").rglob("*.xml")):
        text = read(f)
        try:
            root = ET.fromstring(text)
        except ET.ParseError:
            continue
        lines = {id(e): ln for e, ln in _elements(text, root, "location")}
        for npc in root.findall("npc"):
            ids = [_int(npc.get("id"))] + [_int(n.get("id")) for n in npc.findall("./npcs/npc")]
            for t in npc.findall("teleport"):
                name = t.get("name") or t.get("type")
                for loc in t.findall("location"):
                    out.append((f, ids, name, t.get("type"), loc.attrib, lines.get(id(loc), 0)))
    return out


def scan(ix):
    out = []
    npcs = _npcs(ix)
    classes = _classes(ix)
    cls = lambda i: npcs[i]["type"]
    is_monster = lambda i: i in npcs and _is_a(classes, cls(i), "Monster")

    def add(check, key, f, line, msg):
        out.append({"check": check, "key": key, "file": ix.rel(f), "line": line, "message": msg})

    entries, zone_names, inline, bad_territories = _read_spawns(ix)
    raid_rows = _sql_rows(ix.game / RAID_SQL)
    grand_rows = _sql_rows(ix.game / GRAND_SQL)
    boss_ids = {r[1] for r in raid_rows} | {r[1] for r in grand_rows}
    npc_ini = ix.config / "NPC.ini"
    mob_agro = re.search(r"^\s*AltMobAgroInPeaceZone\s*=\s*(\w+)", read(npc_ini), re.M) if npc_ini.is_file() else None
    peace = _load_zones(ix, {"PeaceZone"}) if mob_agro and mob_agro.group(1).lower() == "false" else []
    water = _load_zones(ix, {"WaterZone"})

    for f, line, name, shape, count in bad_territories:
        add("TERRITORY_INVALID", f"{ix.rel(f)}:territory:{name}", f, line, f"territory '{name}' shape {shape} with {count} node(s) is never registered")

    points = []  # spawn XML entries that stand at their own coordinates
    for e in entries:
        f, line, nid = e["file"], e["line"], e["id"]
        rel = ix.rel(f).split("spawns/", 1)[-1]
        if nid not in npcs:
            add("SPAWN_NPC_MISSING", f"{rel}:npc:{nid}:{line}", f, line, f"npc {nid} has no template")
            continue
        if _is_a(classes, cls(nid), "RaidBoss") or cls(nid) == "SiegeGuard":
            where = "also a raidboss_spawnlist row" if nid in {r[1] for r in raid_rows} else "no raidboss_spawnlist row"
            add("SPAWN_TYPE_SKIPPED", f"{rel}:npc:{nid}:{line}", f, line, f"npc {nid} {npcs[nid]['name']} is type {cls(nid)}, the spawn list skips it ({where})")
            continue
        has_xy = e["x"] != 0 or e["y"] != 0
        zone = e["zone"]
        known = zone in zone_names or any(fl != f for fl in inline.get(zone, ())) or zone in e["seen"]
        if not has_xy and not known:
            late = zone in inline
            add("SPAWN_NO_LOCATION", f"{rel}:npc:{nid}:{line}", f, line,
                f"npc {nid} has no coordinates and zone {zone!r} is " + ("only defined after it in the block" if late else "defined nowhere"))
        if has_xy and not (zone and known):
            points.append(e)
        if nid in boss_ids and not _is_a(classes, cls(nid), "RaidBoss"):
            add("BOSS_DOUBLE_SPAWN", f"{rel}:npc:{nid}:{line}", f, line, f"npc {nid} {npcs[nid]['name']} is in a boss table and also spawned from this list")

    # stacked spawns
    by_id = defaultdict(list)
    for p in points:
        by_id[p["id"]].append(p)
    for nid, lst in by_id.items():
        for i, a in enumerate(lst):
            for b in lst[i + 1:]:
                if max(abs(a["x"] - b["x"]), abs(a["y"] - b["y"])) <= DUP_RADIUS and abs(a["z"] - b["z"]) <= 100:
                    rel = ix.rel(b["file"]).split("spawns/", 1)[-1]
                    add("SPAWN_DUPLICATE", f"{rel}:npc:{nid}:{b['line']}", b["file"], b["line"],
                        f"npc {nid} {npcs[nid]['name']} at {b['x']},{b['y']},{b['z']} repeats {ix.rel(a['file']).split('spawns/', 1)[-1]}:{a['line']} at {a['x']},{a['y']},{a['z']}")

    def flying(i):
        return npcs[i]["flying"] or cls(i) == "FlyTerrainObject"

    def in_water(x, y, z):
        return any(_inside(w, x, y, z) for w in water)

    for p in points:
        nid, x, y, z = p["id"], p["x"], p["y"], p["z"]
        rel = ix.rel(p["file"]).split("spawns/", 1)[-1]
        if is_monster(nid):
            for zn in peace:
                if _inside(zn, x, y, z):
                    add("SPAWN_IN_PEACE", f"{rel}:npc:{nid}:{p['line']}", p["file"], p["line"], f"{npcs[nid]['name']} ({nid}) at {x},{y},{z} is inside peace zone {zn[0]}")
                    break
        if flying(nid):
            continue
        if not is_monster(nid):
            n = _floor_near(ix, x, y, z)
            if n is not None and n > INTERACT:
                add("SPAWN_NO_FLOOR", f"{rel}:npc:{nid}:{p['line']}", p["file"], p["line"], f"{npcs[nid]['name']} ({nid}) at {x},{y},{z}: no geodata floor within {INTERACT} (3D) in {NEAR_XY} units around, nearest is {int(n)} away")
            continue
        fl = _floor(ix, x, y, z)
        if fl is None or fl[0] < GEO_LIMIT or in_water(x, y, fl[1]):
            continue
        d = fl[0]
        add("SPAWN_NO_FLOOR", f"{rel}:npc:{nid}:{p['line']}", p["file"], p["line"], f"{npcs[nid]['name']} ({nid}) at {x},{y},{z}: nearest geodata floor is {'below every layer' if d == float('inf') else str(int(d)) + ' away'}")

    # raid / grand boss tables
    seen_rows = {}
    for n, nid, x, y, z in raid_rows:
        f = ix.game / RAID_SQL
        if nid not in npcs or not _is_a(classes, cls(nid), "RaidBoss"):
            add("BOSS_TABLE_BAD_NPC", f"raid:{nid}", f, n, f"boss_id {nid} is " + ("missing" if nid not in npcs else f"type {cls(nid)}, not a RaidBoss"))
            continue
        if nid in seen_rows:
            add("BOSS_TABLE_DUPLICATE", f"raid:{nid}", f, n, f"boss_id {nid} {npcs[nid]['name']} repeats line {seen_rows[nid]}")
        seen_rows.setdefault(nid, n)
        d = _floor_distance(ix, x, y, z)
        if d is not None and d >= GEO_LIMIT:
            add("SPAWN_NO_FLOOR", f"raid:{nid}", f, n, f"{npcs[nid]['name']} ({nid}) at {x},{y},{z}: nearest geodata floor is {'below every layer' if d == float('inf') else str(int(d)) + ' away'}")
    seen_rows = {}
    for n, nid, x, y, z in grand_rows:
        f = ix.game / GRAND_SQL
        if nid not in npcs:
            add("BOSS_TABLE_BAD_NPC", f"grand:{nid}", f, n, f"boss_id {nid} is missing")
        if nid in seen_rows:
            add("BOSS_TABLE_DUPLICATE", f"grand:{nid}", f, n, f"boss_id {nid} repeats line {seen_rows[nid]}")
        seen_rows.setdefault(nid, n)

    # the 300 limit that is really 17.3
    spawn_java = ix.java / "org" / "l2jmobius" / "gameserver" / "model" / "spawns" / "Spawn.java"
    if spawn_java.is_file():
        text = read(spawn_java)
        m = re.search(r"calculateDistance\([^;]*?\btrue,\s*true\)\s*<\s*(\d+)", text)
        if m:
            snapped = 0
            for p in points:
                if is_monster(p["id"]) and not flying(p["id"]) and not in_water(p["x"], p["y"], p["z"]):
                    d = _floor_distance(ix, p["x"], p["y"], p["z"])
                    snapped += d is not None and SNAP_SQUARED ** 0.5 <= d < GEO_LIMIT
            add("SPAWN_Z_SNAP_SQUARED", "Spawn.java:calculateDistance", spawn_java, text.count("\n", 0, m.start()) + 1,
                f"squared distance compared with {m.group(1)}: ground only snaps within {int(int(m.group(1)) ** 0.5)} units; {snapped} monster point spawns have ground 18-299 off and keep their data z")

    # teleporters
    tele = _teleports(ix)
    lists = defaultdict(set)
    coords = defaultdict(lambda: defaultdict(set))  # (npc id, list name) -> x,y,z -> names
    for f, ids, name, ttype, a, line in tele:
        rel = ix.rel(f).split("teleporters/", 1)[-1]
        for i in ids:
            lists[(i, name)].add(f)
            if i is not None and i not in npcs:
                add("TELEPORT_NPC_MISSING", f"{rel}:npc:{i}", f, line, f"teleporter npc {i} has no template")
            if a.get("name") is not None:
                coords[(i, name)][(a.get("x"), a.get("y"), a.get("z"))].add((a["name"], f, line))
        fee = _int(a.get("feeId"), 57)
        if fee not in ix.items and (_int(a.get("feeCount"), 0) > 0 or ttype != "NORMAL"):
            add("TELEPORT_FEE_ITEM_MISSING", f"{rel}:fee:{fee}:{line}", f, line, f"location {a.get('name')!r} charges item {fee}, which does not exist")
        x, y, z = _int(a.get("x")), _int(a.get("y")), _int(a.get("z"))
        if None not in (x, y, z):
            d = _floor_distance(ix, x, y, z)
            if d is not None and d >= GEO_LIMIT:
                add("TELEPORT_NO_FLOOR", f"{rel}:{x},{y},{z}", f, line, f"{a.get('name')!r} at {x},{y},{z}: nearest geodata floor is {'below every layer' if d == float('inf') else str(int(d)) + ' away'}")
    for (i, name), files in lists.items():
        if len(files) > 1 and i in npcs:
            f = sorted(files)[-1]
            add("TELEPORT_LIST_OVERRIDDEN", f"npc:{i}:{name}", f, 0, f"npc {i} list {name!r} is in {', '.join(ix.rel(x).split('teleporters/', 1)[-1] for x in sorted(files))}")
    for (i, lname), spots in coords.items():
        for xyz, names in spots.items():
            if len({n for n, _f, _l in names}) > 1:
                first = sorted(names, key=lambda t: (str(t[1]), t[2]))[0]
                add("TELEPORT_SAME_COORDS_NAMES", f"npc:{i}:{lname}:{','.join(xyz)}", first[1], first[2], f"npc {i} list {lname!r} sends {' and '.join(repr(n) for n in sorted({n for n, _f, _l in names}))} to {','.join(xyz)}")
    return out
