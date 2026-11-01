#!/usr/bin/env python3
"""Build the Living Population travel catalog (towns and hunting zones) from the game's own data.

Living bots travel like players: they hunt in a named zone that fits their level, use a Scroll of Escape (or walk)
to a town to shop, and pay a gatekeeper to reach their next zone. This tool writes the catalog they use:

    dist/game/modules/living-population/data/zones.xml

It combines a HAND-PICKED list of well-known leveling zones (ZONES below, name and level range chosen by the
maintainer) with the server's own data, so every coordinate is real:

- the gatekeeper teleport point and fee for each zone comes from data/teleporters/town/*.xml,
- the hunting spots inside a zone are real monster spawn points (data/spawns) whose level fits the zone, and the
  zone lists those monsters with their spawn counts (cold bots earn from their real drop lists),
- each town's Scroll of Escape arrival point comes from data/mapregion/*.xml,
- each town's gatekeeper and grocer positions come from data/spawns (the grocer is the merchant whose buy list
  sells Scrolls of Escape),
- each town's Newbie Guide (the NPC whose own dialog links default/SupportMagic.htm, levels 8-25) is placed from
  data/spawns,
- the islands (ISLANDS below) are hand-placed boxes; bots never walk across the water to or from one,
- each town's class masters come from the village master scripts (data/scripts/village_master/*Change*), one per
  script, placed from data/spawns. They change a bot's class and teach its skills.
- each town's trainers are the NPCs data/SkillLearn.xml lets teach skills (the guild masters in every village and
  town), placed from data/spawns, with the classes each teaches. A bot learns its skills from one in the town it is in.
- each town's other shops (traders, warehouse keepers, blacksmiths and the like, by their title in data/stats/npcs,
  see SHOP_TITLES) are placed from data/spawns. A bot visits one or two of them on some town visits, in a random order
  with the grocer, so bots do not all walk the same way.

Edit ZONES to change which zones bots use or their level ranges, then re-run:

    cd "L2J_Mobius_CT_0_Interlude github"
    python3 tools/build_living_zones.py
"""

import glob
import math
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "dist", "game", "data")
OUT = os.path.join(ROOT, "dist", "game", "modules", "living-population", "data", "zones.xml")

SCROLL_OF_ESCAPE = 736
SPOT_RADIUS = 6000  # how far from the teleport point a monster spawn may be to count as part of the zone
STARTER_RADIUS = 16000
MAX_SPOTS = 8
LEVEL_SLACK = 2  # a spawn counts when its level is within the zone range widened by this

# Hand-picked leveling zones: (gatekeeper destination name, min level, max level). The name must match a
# gatekeeper destination in data/teleporters/town exactly. Level ranges follow the monsters actually spawned
# around each teleport point, rounded to the ranges players know.
# Zones entered through an NPC after the gatekeeper hop (the gatekeeper drops you outside, the entrance NPC sends you in). The
# bots go straight to the inside point for the gatekeeper's fee: Siff (30427) charges nothing, so the whole trip costs that fee.
INSIDE = {
    "Elven Ruins": (48586, 248459, -6160),  # Siff, "TI Dungeon outside -> inside"; Tiramisa (30429) is the way out
}

ZONES = [
    # Early levels, near the starting villages
    ("Obelisk of Victory", 6, 12),
    ("Talking Island, Western Territory (Northern Area)", 11, 15),
    ("Singing Waterfall", 11, 16),
    ("Elven Forest", 10, 15),
    ("Elven Fortress", 10, 14),
    ("Swampland", 12, 16),
    ("The Immortal Plateau", 11, 15),
    ("Frozen Waterfall", 13, 17),
    ("Abandoned Coal Mines", 12, 17),
    ("Western Mining Zone (Central Shore)", 12, 16),
    ("Fellmere Harvesting Grounds", 14, 18),
    ("Elven Ruins", 15, 20),
    # 15 to 25
    ("Eastern Mining Zone (Northeastern Shore)", 17, 21),
    ("Windmill Hill", 17, 21),
    ("Abandoned Camp", 17, 23),
    ("Ruins of Agony", 17, 22),
    ("Ruins of Despair", 18, 23),
    ("Spider Nest", 17, 20),
    ("Langk Lizardman Dwellings", 19, 24),
    ("The Immortal Plateau, Southern Region", 19, 24),
    ("Mithril Mines", 20, 25),
    ("Windawood Manor", 21, 25),
    # 24 to 35
    ("Plains of Dion", 23, 27),
    ("Orc Barracks", 24, 30),
    ("Forgotten Temple", 26, 30),
    ("Fortress of Resistance", 26, 31),
    ("Windy Hill", 27, 31),
    ("Crypts of Disgrace", 28, 33),
    ("The Ant Nest", 28, 35),
    ("Breka's Stronghold", 29, 35),
    ("Plunderous Plains", 30, 36),
    # 35 to 45
    ("Cruma Tower", 35, 45),
    ("Bee Hive", 35, 39),
    ("Plains of the Lizardmen", 35, 40),
    ("Field of Whispers", 35, 39),
    ("Field of Silence", 36, 40),
    ("Alligator Island", 39, 43),
    ("Sea of Spores", 40, 44),
    ("Ivory Tower", 41, 46),
    ("Devil's Isle", 43, 48),
    ("Den of Evil", 44, 50),
    # 45 to 60
    ("Tanor Canyon", 46, 51),
    ("Enchanted Valley, Southern Region", 47, 52),
    ("Pavel Ruins", 48, 52),
    ("Forest of Mirrors", 50, 60),
    ("Outlaw Forest", 50, 56),
    ("Hardin's Private Academy", 52, 56),
    ("Forsaken Plains", 54, 59),
    ("Silent Valley", 55, 61),
    ("Skyshadow Meadow", 56, 61),
    ("Seal of Shilen", 55, 63),
    # 58 to 80
    ("Fields of Massacre", 58, 70),
    ("Valley of Saints", 60, 64),
    ("Forest of the Dead", 62, 68),
    ("Tower of Insolence", 64, 73),
    ("Swamp of Screams", 66, 70),
    ("Wall of Argos", 67, 71),
    ("Blazing Swamp", 70, 75),
    ("Hot Springs", 72, 76),
    ("Ketra Orc Outpost", 72, 80),
    ("Varka Silenos Stronghold", 76, 80),
    ("Monastery of Silence", 78, 80),
]

# Newbie grounds around each starting village: (zone name, race, gatekeeper destination used as the center,
# min level, max level). A new bot hunts here first, like a new player.
STARTER_ZONES = [
    ("Talking Island newbie grounds", "Human", "Talking Island Village", 1, 10),
    ("Elven Village newbie grounds", "Elf", "Elven Village", 1, 10),
    ("Dark Elf Village newbie grounds", "DarkElf", "Dark Elf Village", 1, 10),
    ("Orc Village newbie grounds", "Orc", "Orc Village", 1, 10),
    ("Dwarven Village newbie grounds", "Dwarf", "Dwarven Village", 1, 10),
]

# Islands: land the water separates from the mainland, as a box (name, min x, max x, min y, max y). Bots never walk
# on or off an island; they take a Scroll of Escape or a gatekeeper, and they shop in a town on their own land
# (FPC-277). Everything outside these boxes is the mainland. Each box must hold the whole island and no mainland.
ISLANDS = [
    ("Talking Island", -131072, -60000, 196608, 270000),
    ("Devil's Isle", 36000, 56000, 196000, 220000),
    ("Elven Ruins", 40000, 54000, 238000, 254000),  # the Talking Island dungeon: only Tiramisa or a scroll gets out
]


def load_npcs():
    """npc id -> (level, type, name)"""
    npcs = {}
    for path in glob.glob(os.path.join(DATA, "stats", "npcs", "*.xml")):
        for match in re.finditer(r'<npc id="(\d+)" level="(\d+)" type="(\w+)" name="([^"]*)"', open(path, encoding="utf-8").read()):
            npcs[int(match.group(1))] = (int(match.group(2)), match.group(3), match.group(4))
    return npcs


# NPC titles of the town shops a bot may look in on a town visit besides the grocer (castle and manor merchants carry
# their town's name as a title and are left out).
SHOP_TITLES = ("Trader", "Weapons Trader", "Armor Trader", "Jeweler", "Magic Trader", "Grocer", "Warehouse Keeper",
               "Blacksmith", "Spellbook Seller", "Mineral Trader", "Amulet Seller")


def load_titles():
    """npc id -> title, for the NPCs that have one."""
    titles = {}
    for path in glob.glob(os.path.join(DATA, "stats", "npcs", "*.xml")):
        for match in re.finditer(r'<npc id="(\d+)"[^>]* title="([^"]*)"', open(path, encoding="utf-8").read()):
            titles[int(match.group(1))] = match.group(2)
    return titles


def load_spawns(npcs, pattern=os.path.join("**", "*.xml")):
    """Every spawn as (npc id, x, y, z, count). Territory spawns use the territory centroid."""
    out = []
    for path in glob.glob(os.path.join(DATA, "spawns", pattern), recursive=True):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        for spawn in root.iter("spawn"):
            # A territory carries its height band (minZ/maxZ) on the territory element, not on its nodes; the middle of
            # the band is a ground height the server can snap to the right layer.
            nodes = []
            heights = []
            for territory in spawn.iter("territory"):
                low, high = territory.get("minZ"), territory.get("maxZ")
                if low is not None and high is not None:
                    heights.append((int(low) + int(high)) // 2)
                nodes.extend((int(n.get("x")), int(n.get("y"))) for n in territory.iter("node"))
            centroid = None
            if nodes:
                z = (sum(heights) // len(heights)) if heights else 0
                centroid = (sum(n[0] for n in nodes) // len(nodes), sum(n[1] for n in nodes) // len(nodes), z)
            for npc in spawn.iter("npc"):
                npc_id = int(npc.get("id"))
                if npc_id not in npcs:
                    continue
                count = int(npc.get("count") or 1)
                if npc.get("x") is not None:
                    out.append((npc_id, int(npc.get("x")), int(npc.get("y")), int(npc.get("z")), count))
                elif centroid:
                    out.append((npc_id, centroid[0], centroid[1], centroid[2], count))
    return out


def load_gatekeepers():
    """gatekeeper npc id -> {destination name: (x, y, z, fee)} for the NORMAL (adena) lists."""
    out = {}
    for path in glob.glob(os.path.join(DATA, "teleporters", "town", "*.xml")):
        root = ET.parse(path).getroot()
        for npc in root.iter("npc"):
            routes = out.setdefault(int(npc.get("id")), {})
            for teleport in npc.iter("teleport"):
                if teleport.get("type") != "NORMAL":
                    continue
                for loc in teleport.iter("location"):
                    if loc.get("feeId") not in (None, "57"):
                        continue
                    routes[loc.get("name")] = (int(loc.get("x")), int(loc.get("y")), int(loc.get("z")), int(loc.get("feeCount") or 0))
    return out


# Map region files that are real towns (others such as DMZ, colosseum or the GM regions reuse town respawn points).
TOWN_REGION_FILES = ("_town.xml", "giran_habor.xml", "town_of_schuttgart.xml")

# Friendlier names for the region "town" labels the data uses.
TOWN_NAMES = {
    "Darkelven Town": "Dark Elf Village",
    "Elven Town": "Elven Village",
    "Dwarven Town": "Dwarven Village",
    "Orc Town": "Orc Village",
    "Talking Island Town": "Talking Island Village",
    "Giran Habor": "Giran Harbor",
    "Gludin Castle Town": "Gludin Village",
    "Gludio Castle Town": "Gludio",
    "Dion Castle Town": "Dion",
    "Giran Castle Town": "Giran",
    "Oren Castle Town": "Oren",
    "Aden Castle Town": "Aden",
    "Heine Town": "Heine",
    "Goddard Town": "Goddard",
    "Rune Town": "Rune",
    "Town of Schuttgart": "Schuttgart",
}


def load_regions():
    """Town regions as (town name, first non-chaotic respawn point)."""
    out = []
    for path in glob.glob(os.path.join(DATA, "mapregion", "*.xml")):
        if not path.endswith(TOWN_REGION_FILES):
            continue
        root = ET.parse(path).getroot()
        for region in root.iter("region"):
            town = region.get("town")
            points = [p for p in region.iter("respawnPoint") if p.get("isChaotic") != "true"]
            if town and points:
                p = points[0]
                out.append((TOWN_NAMES.get(town, town), (int(p.get("X")), int(p.get("Y")), int(p.get("Z")))))
    return out


def grocer_ids():
    """Merchants whose buy list sells Scrolls of Escape (buy list files are named <npc id><list number>)."""
    ids = set()
    for path in glob.glob(os.path.join(DATA, "buylists", "*.xml")):
        text = open(path, encoding="utf-8").read()
        if re.search(r'<item id="%d"' % SCROLL_OF_ESCAPE, text):
            npc = re.search(r'<npcs>\s*<npc>(\d+)</npc>', text)
            if npc:
                ids.add(int(npc.group(1)))
            else:
                ids.add(int(os.path.basename(path)[:5]))
    return ids


def guide_ids():
    """Newbie Guides: NPCs whose own dialog (data/html/default/<npc id>.htm) links the support-magic page."""
    ids = set()
    for path in glob.glob(os.path.join(DATA, "html", "default", "*.htm")):
        name = os.path.basename(path)
        if re.fullmatch(r"\d+\.htm", name) and "default/SupportMagic.htm" in open(path, encoding="utf-8").read():
            ids.add(int(name[:-4]))
    return ids


def class_masters():
    """npc id -> class-change script name, from the village master scripts (the masters also teach their skills)."""
    masters = {}
    for path in sorted(glob.glob(os.path.join(DATA, "scripts", "village_master", "*Change*", "*.java"))):
        script = os.path.splitext(os.path.basename(path))[0]
        block = re.search(r"int\[\] NPCS =\s*\{(.*?)\}", open(path, encoding="utf-8").read(), re.S)
        if block:
            for npc_id in re.findall(r"\b(\d{5})\b", block.group(1)):
                masters.setdefault(int(npc_id), script)
    return masters


def skill_trainers():
    """npc id -> the class ids it teaches skills to, from data/SkillLearn.xml (as the game server reads it)."""
    trainers = {}
    for npc in ET.parse(os.path.join(DATA, "SkillLearn.xml")).getroot().iter("npc"):
        classes = sorted(int(c.text) for c in npc.iter("classId"))
        if classes:
            trainers[int(npc.get("id"))] = classes
    return trainers


def dist(a, b):
    return math.hypot(a[0] - b[0], a[1] - b[1])


def pick_spots(center, spawns, npcs, lo, hi, radius):
    """Up to MAX_SPOTS monster spawn points near center whose level fits, spread out (farthest-point sampling)."""
    candidates = []
    for npc_id, x, y, z, _count in spawns:
        level, kind, _name = npcs[npc_id]
        if kind != "Monster":
            continue
        if (lo - LEVEL_SLACK) <= level <= (hi + LEVEL_SLACK) and dist((x, y), center) <= radius:
            candidates.append((x, y, z))
    if not candidates:
        return []
    candidates.sort(key=lambda p: dist(p, center))
    chosen = [candidates[0]]
    while len(chosen) < MAX_SPOTS:
        best = max(candidates, key=lambda p: min(dist(p, c) for c in chosen))
        if min(dist(best, c) for c in chosen) < 400:
            break
        chosen.append(best)
    return chosen


def zone_monsters(center, spawns, npcs, lo, hi, radius):
    """The monsters a bot hunting there meets, as {npc id: spawn count}, so cold bots earn from their real drop lists."""
    counts = {}
    for npc_id, x, y, _z, count in spawns:
        level, kind, _name = npcs[npc_id]
        if kind != "Monster":
            continue
        if (lo - LEVEL_SLACK) <= level <= (hi + LEVEL_SLACK) and dist((x, y), center) <= radius:
            counts[npc_id] = counts.get(npc_id, 0) + count
    return counts


def monster_lines(counts):
    return ['\t\t<monster npcId="%d" count="%d" />' % (npc_id, counts[npc_id]) for npc_id in sorted(counts)]


SIGNS_BEGIN = "\t<!-- signs:begin (generated by build_living_zones.py, the Seven Signs dungeons) -->"
SIGNS_END = "\t<!-- signs:end -->"
SIGNS_MARGIN = 1500  # around the dungeon's spawn area, for the island box
SIGNS_BAND = 400  # above and below the dungeon's lowest and highest spawn or spot, for the island's z band


def signs_blocks(npcs, towns, spawns):
    """The Catacombs and Necropolises: one island box and one zone each, all read from the datapack.

    The entrance is the Ziggurat gatekeeper (the NPC whose html has a cata/necro bypass) whose free teleport lands inside
    the dungeon's spawn area (data/spawns/Catacombs); the zone's <entrance> is where that gatekeeper stands (data/spawns), its
    free teleport is the zone's landing (the <spot>s are inside). A bot walks from the nearest town to the entrance.
    The Dusk priestess' hunting-grounds list (scripts/ai/others/HuntingGroundsTeleport/hg_<town>.htm) is the quicker way for a bot
    that holds Ancient Adena: a zone gets a <teleport> from each town whose list names the dungeon, landing outdoors where the list says
    (a walk from the entrance), with the Ancient Adena it costs (hg_, and low_<town>.htm for a Gnosis member of the winning side). Each
    town's Dusk priestess (<priest>, the odd one of the script's npc pairs) is where a bot takes its seal stones.
    """
    entrances = {}
    for path in glob.glob(os.path.join(DATA, "html", "teleporter", "*.htm")):
        text = open(path, encoding="utf-8", errors="ignore").read()
        kind = "catacomb" if re.search(r"npc_%objectId%_cata \d", text) else "necropolis" if re.search(r"npc_%objectId%_necro \d", text) else None
        npc_id = int(os.path.basename(path)[:-4]) if kind and os.path.basename(path)[:-4].isdigit() else None
        tele = os.path.join(DATA, "teleporters", "dungeon", "%s.xml" % npc_id)
        if npc_id and os.path.exists(tele):
            loc = ET.parse(tele).getroot().find(".//location")
            entrances[npc_id] = (kind, int(loc.get("x")), int(loc.get("y")), int(loc.get("z")))
    first_spawn = {}
    for spawn in spawns:
        first_spawn.setdefault(spawn[0], spawn[1:4])
    script = open(os.path.join(DATA, "scripts", "ai", "others", "HuntingGroundsTeleport", "HuntingGroundsTeleport.java"), encoding="utf-8").read()
    dawn_ids = set(int(i) for i in re.findall(r"\d+", re.search(r"DAWN_NPCS =\s*\{(.*?)\}", script, re.S).group(1)))
    priests = {}  # hg key -> (the Dusk priestess' npc id, x, y, z)
    dawn_priests = {}  # hg key -> (the Priest of Dawn's npc id, x, y, z): where a Dawn member takes its stones
    for first, second, key in re.findall(r"case (\d+):\s*case (\d+):\s*\{\s*htmltext = check \? \"low_(\w+)\.htm\"", script):
        dusk = [int(i) for i in (first, second) if int(i) not in dawn_ids]
        assert len(dusk) == 1, key
        priests[key] = (dusk[0],) + tuple(first_spawn[dusk[0]])
        dawn = [int(i) for i in (first, second) if int(i) in dawn_ids]
        assert len(dawn) == 1, key
        dawn_priests[key] = (dawn[0],) + tuple(first_spawn[dawn[0]])
    towns_of = {}  # landing (x, y, z) of a priestess list -> the towns that list it, with the label
    hg_town = {"aden": "Aden", "dion": "Dion", "giran": "Giran", "gludin": "Gludin Village", "gludio": "Gludio", "goddard": "Goddard", "heine": "Heine", "hw": "Hunters Village", "oren": "Oren", "rune": "Rune", "schuttgart": "Schuttgart"}
    lows = {}  # (landing x, y, z, town) -> the cost for a Gnosis member of the winning side
    for path in sorted(glob.glob(os.path.join(DATA, "scripts", "ai", "others", "HuntingGroundsTeleport", "hg_*.htm"))):
        key = os.path.basename(path)[3:-4]
        if key not in hg_town:
            continue
        assert hg_town[key] in towns, key
        for x, y, z, cost, label in re.findall(r"SevenSigns 11 (-?\d+) (-?\d+) (-?\d+) (\d+)\">([^<]*?) - ", open(path, encoding="utf-8").read()):
            towns_of.setdefault((int(x), int(y), int(z)), (label, {}))[1][hg_town[key]] = int(cost)
        for x, y, z, cost in re.findall(r"SevenSigns 11 (-?\d+) (-?\d+) (-?\d+) (\d+)\"", open(os.path.join(os.path.dirname(path), "low_" + key + ".htm"), encoding="utf-8").read()):
            lows[(int(x), int(y), int(z), hg_town[key])] = int(cost)
    keywords = {"sacrifice": "sacrifice", "patriot": "patriots", "devotion": "devotion", "dark omens": "darkomens", "pilgrim": "pilgrims", "heretic": "heretic", "branded": "branded", "worship": "worship", "martyrdom": "martyrdom", "disciple": "disciples", "witch": "witch", "forbidden": "forbiddenpath", "apostate": "apostate", "saint": "saints"}
    reach = {}  # dungeon file stem (lower case) -> {town: (landing, Ancient Adena, low Ancient Adena)}
    for (lx, ly, lz), (label, listed) in towns_of.items():
        hit = [stem for word, stem in keywords.items() if word in label.lower()]
        assert len(hit) == 1, label
        reach.setdefault(hit[0], {}).update({t: ((lx, ly, lz), cost, lows[(lx, ly, lz, t)]) for t, cost in listed.items()})
    boxes, zones, problems = [], [], []
    for path in sorted(glob.glob(os.path.join(DATA, "spawns", "Catacombs", "*.xml"))):
        name = re.sub(r"(?<=[a-z])(?=[A-Z])", " ", os.path.basename(path)[:-4]).replace(" Of ", " of ").replace(" The ", " the ")
        nodes = [(int(n.get("x")), int(n.get("y"))) for n in ET.parse(path).getroot().iter("node")]
        box = (min(n[0] for n in nodes), max(n[0] for n in nodes), min(n[1] for n in nodes), max(n[1] for n in nodes))
        door = [(i, e) for i, e in entrances.items() if box[0] - 3000 <= e[1] <= box[1] + 3000 and box[2] - 3000 <= e[2] <= box[3] + 3000]
        if len(door) != 1:
            problems.append("%s: %d entrances" % (name, len(door)))
            continue
        npc_id, (kind, ix, iy, iz) = door[0]
        gate = first_spawn[npc_id]
        spawns = load_spawns(npcs, os.path.join("Catacombs", os.path.basename(path)))
        spawns = [s for s in spawns if box[0] <= s[1] <= box[1] and box[2] <= s[2] <= box[3]]
        levels = [npcs[s[0]][0] for s in spawns if npcs[s[0]][1] == "Monster"]
        lo, hi = min(levels), max(levels)
        center = ((box[0] + box[1]) // 2, (box[2] + box[3]) // 2)
        radius = int(dist(center, (box[0], box[2]))) + SIGNS_MARGIN
        spots = pick_spots(center, spawns, npcs, lo, hi, radius)
        monsters = zone_monsters(center, spawns, npcs, lo, hi, radius)
        mob_level = sum(npcs[i][0] * c for i, c in monsters.items()) / max(1, sum(monsters.values()))
        listed = [k for stem, k in reach.items() if stem in os.path.basename(path)[:-4].lower()]
        if len(listed) != 1:
            problems.append("%s: %d priestess lists" % (name, len(listed)))
            continue
        town = sorted(listed[0].items())
        xs = [box[0], box[1], ix] + [p[0] for p in spots]
        ys = [box[2], box[3], iy] + [p[1] for p in spots]
        zs = [iz] + [p[2] for p in spots] + [s[3] for s in spawns]
        # The dungeon lies under the surface in the same x/y: the island is a box in x/y and a band in z.
        island = (min(xs) - SIGNS_MARGIN, max(xs) + SIGNS_MARGIN, min(ys) - SIGNS_MARGIN, max(ys) + SIGNS_MARGIN, min(zs) - SIGNS_BAND, max(zs) + SIGNS_BAND)
        boxes.append((name, island))
        zones.append((name, kind, lo, hi, mob_level, town, (ix, iy, iz), spots, monsters, (npc_id,) + tuple(gate)))
    # A box must not swallow a town, another dungeon's door or a surface zone's spot: the mainland would lose it.
    for name, (a, b, c, d, lo_z, hi_z) in boxes:
        for t, entry in towns.items():
            if a <= entry["arrival"][0] <= b and c <= entry["arrival"][1] <= d and lo_z <= entry["arrival"][2] <= hi_z:
                problems.append("%s: island box holds the town %s" % (name, t))
    out = [SIGNS_BEGIN]
    for name, (a, b, c, d, lo_z, hi_z) in boxes:
        out.append('\t<island name="%s" minX="%d" maxX="%d" minY="%d" maxY="%d" minZ="%d" maxZ="%d" />' % (name, a, b, c, d, lo_z, hi_z))
    for key, (npc_id, px, py, pz) in sorted(priests.items()):
        out.append('\t<priest town="%s" npcId="%d" x="%d" y="%d" z="%d" />' % (hg_town[key], npc_id, px, py, pz))
    for key, (npc_id, px, py, pz) in sorted(dawn_priests.items()):
        out.append('\t<dawnPriest town="%s" npcId="%d" x="%d" y="%d" z="%d" />' % (hg_town[key], npc_id, px, py, pz))
    for name, kind, lo, hi, mob_level, town, (ix, iy, iz), spots, monsters, gate in zones:
        out.append('\t<zone name="%s" minLevel="%d" maxLevel="%d" mobLevel="%.1f" signs="%s">' % (name, lo, hi, mob_level, kind))
        out.append('\t\t<entrance npcId="%d" x="%d" y="%d" z="%d" landX="%d" landY="%d" landZ="%d" />' % (gate + (ix, iy, iz)))
        out.extend('\t\t<teleport town="%s" x="%d" y="%d" z="%d" fee="0" ancient="%d" ancientLow="%d" />' % ((t,) + land + (cost, low)) for t, (land, cost, low) in town)
        out.extend('\t\t<spot x="%d" y="%d" z="%d" />' % p for p in spots)
        out.extend(monster_lines(monsters))
        out.append("\t</zone>")
    out.append(SIGNS_END)
    return out, boxes, problems


def strip_dungeon_spots(text, islands, npcs):
    """Takes the dungeons out of the surface zones that picked them up (Forest of Mirrors held spots and monsters of the Catacomb of the Witch,
    Fields of Massacre those of the Necropolis of the Disciples: the datapack territories of a dungeon sit under the surface at the same x/y).
    A spot inside a dungeon's island is dropped, the zone's rest points are renumbered, and the monsters that spawn only in the dungeon files go with it.
    shortcut: such a zone keeps its remaining spots (fewer than eight), upgrade by re-picking spots with the dungeon files excluded when the whole catalog is regenerated."""
    only = set()
    others = set()
    for path in glob.glob(os.path.join(DATA, "spawns", "**", "*.xml"), recursive=True):
        ids = set(int(i) for i in re.findall(r'<npc id="(\d+)"', open(path, encoding="utf-8", errors="ignore").read()))
        (only if os.sep + "Catacombs" + os.sep in path else others).update(ids)
    only -= others
    head, tail = text[:text.index(SIGNS_BEGIN)], text[text.index(SIGNS_BEGIN):]

    def inside(x, y, z):
        return any(a <= x <= b and c <= y <= d and lo <= z <= hi for _n, (a, b, c, d, lo, hi) in islands)

    def fix(match):
        zone = match.group(0)
        spots = [(int(x), int(y), int(z)) for x, y, z in re.findall(r'<spot x="(-?\d+)" y="(-?\d+)" z="(-?\d+)"', zone)]
        gone = [i for i, sp in enumerate(spots) if inside(*sp)]
        if not gone:
            return zone
        keep = {old: new for new, old in enumerate(i for i in range(len(spots)) if i not in gone)}
        lines = []
        index = -1
        for line in zone.split("\n"):
            if "<spot " in line:
                index += 1
                if index in gone:
                    continue
            rest = re.search(r'<rest spot="(\d+)"', line)
            if rest:
                if int(rest.group(1)) not in keep:
                    continue
                line = line.replace('spot="%s"' % rest.group(1), 'spot="%d"' % keep[int(rest.group(1))], 1)
            mon = re.search(r'<monster npcId="(\d+)"', line)
            if mon and int(mon.group(1)) in only:
                continue
            lines.append(line)
        zone = "\n".join(lines)
        counts = {int(i): int(c) for i, c in re.findall(r'<monster npcId="(\d+)" count="(\d+)"', zone)}
        level = sum(npcs[i][0] * c for i, c in counts.items()) / max(1, sum(counts.values()))
        return re.sub(r'mobLevel="[\d.]+"', 'mobLevel="%.1f"' % level, zone, count=1)

    return re.sub(r'\t<zone name="[^"]*"[^>]*>.*?\t</zone>', fix, head, flags=re.S) + tail


def main():
    npcs = load_npcs()
    spawns = load_spawns(npcs)
    gatekeepers = load_gatekeepers()
    regions = load_regions()
    grocers = grocer_ids()
    masters = class_masters()
    trainers = skill_trainers()
    titles = load_titles()
    guides = guide_ids()

    def nearest_region(point):
        return min(regions, key=lambda r: dist(r[1], point))

    positions = {}
    for npc_id, x, y, z, _count in spawns:
        positions.setdefault(npc_id, (x, y, z))

    # Towns: one per gatekeeper that has a spawn, named after the town region it stands in.
    towns = {}
    for npc_id in sorted(gatekeepers):
        if npc_id not in positions:
            continue
        pos = positions[npc_id]
        town, arrival = nearest_region(pos)
        if dist(arrival, pos) > 6000:
            continue
        entry = towns.setdefault(town, {"arrival": arrival, "gatekeepers": [], "grocers": [], "masters": {}, "trainers": [], "shops": [], "guides": []})
        entry["gatekeepers"].append((npc_id, pos))
    for npc_id in sorted(grocers):
        if npc_id not in positions:
            continue
        pos = positions[npc_id]
        town, arrival = nearest_region(pos)
        # A grocer may stand farther from the arrival point than 6000 when it is next to a gatekeeper (Rune's stands
        # on the lower level, by the gatekeeper there).
        if town in towns and (dist(arrival, pos) <= 6000 or any(dist(g, pos) <= 3000 for _gk, g in towns[town]["gatekeepers"])):
            towns[town]["grocers"].append((npc_id, pos))
    for npc_id in sorted(guides):
        if npc_id not in positions:
            continue
        pos = positions[npc_id]
        town, arrival = nearest_region(pos)
        if town in towns and dist(arrival, pos) <= 6000:
            towns[town]["guides"].append((npc_id, pos))
    for npc_id in sorted(masters):
        if npc_id not in positions:
            continue
        pos = positions[npc_id]
        town, arrival = nearest_region(pos)
        if town in towns and dist(arrival, pos) <= 6000:
            towns[town]["masters"].setdefault(masters[npc_id], (npc_id, pos))
    for npc_id in sorted(trainers):
        if npc_id not in positions:
            continue
        pos = positions[npc_id]
        town, arrival = nearest_region(pos)
        if town in towns and dist(arrival, pos) <= 6000:
            towns[town]["trainers"].append((npc_id, pos, trainers[npc_id]))
    for npc_id in sorted(titles):
        if titles[npc_id] not in SHOP_TITLES or npc_id in grocers or npc_id in masters or npc_id in trainers or npc_id in gatekeepers or npc_id not in positions:
            continue
        pos = positions[npc_id]
        town, arrival = nearest_region(pos)
        # Like the grocer, a shop may stand farther than 6000 from the arrival point when it is next to the gatekeeper or the
        # grocer (Rune's traders stand on the lower level with both).
        if town in towns and (dist(arrival, pos) <= 6000 or any(dist(g, pos) <= 3000 for _id, g in towns[town]["gatekeepers"] + towns[town]["grocers"])):
            towns[town]["shops"].append((npc_id, pos))

    def routes_to(destination):
        found = []
        for town, entry in towns.items():
            for npc_id, _pos in entry["gatekeepers"]:
                route = gatekeepers[npc_id].get(destination)
                if route:
                    found.append((town, route))
        return found

    signs, signs_islands, signs_problems = signs_blocks(npcs, towns, spawns)
    if "--signs" in sys.argv:
        # Splice only the Seven Signs block into the committed file: every other byte stays as it is.
        text = open(OUT, encoding="utf-8").read()
        if SIGNS_BEGIN in text:
            text = text[:text.index(SIGNS_BEGIN)] + text[text.index(SIGNS_END) + len(SIGNS_END) + 1:]
        text = text.replace("</zones>", "\n".join(signs) + "\n</zones>")
        text = strip_dungeon_spots(text, [(n, box) for n, box in signs_islands], npcs)
        for name, (a, b, c, d, lo_z, hi_z) in signs_islands:
            for x, y, z in re.findall(r'<spot x="(-?\d+)" y="(-?\d+)" z="(-?\d+)"', text[:text.index(SIGNS_BEGIN)]):
                if a <= int(x) <= b and c <= int(y) <= d and lo_z <= int(z) <= hi_z:
                    signs_problems.append("%s: island box holds a spot of another zone (%s,%s,%s)" % (name, x, y, z))
        with open(OUT, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(text)
        print("Spliced %d Seven Signs zones." % len(signs_islands))
        for problem in signs_problems:
            print("  problem: " + problem)
        return 1 if signs_problems else 0

    problems = []
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             "<!-- GENERATED by tools/build_living_zones.py. Edit the ZONES list in that tool and re-run it. -->",
             "<zones>"]
    for town in sorted(towns):
        entry = towns[town]
        ax, ay, az = entry["arrival"]
        lines.append('\t<town name="%s" x="%d" y="%d" z="%d">' % (town, ax, ay, az))
        for npc_id, (x, y, z) in entry["gatekeepers"]:
            lines.append('\t\t<gatekeeper npcId="%d" x="%d" y="%d" z="%d" />' % (npc_id, x, y, z))
        for npc_id, (x, y, z) in entry["grocers"]:
            lines.append('\t\t<grocer npcId="%d" x="%d" y="%d" z="%d" />' % (npc_id, x, y, z))
        for npc_id, (x, y, z) in entry["guides"][:1]:
            lines.append('\t\t<newbieGuide npcId="%d" x="%d" y="%d" z="%d" />' % (npc_id, x, y, z))
        for script in sorted(entry["masters"]):
            npc_id, (x, y, z) = entry["masters"][script]
            lines.append('\t\t<master script="%s" npcId="%d" x="%d" y="%d" z="%d" />' % (script, npc_id, x, y, z))
        for npc_id, (x, y, z), classes in entry["trainers"]:
            lines.append('\t\t<trainer npcId="%d" x="%d" y="%d" z="%d" classes="%s" />' % (npc_id, x, y, z, ",".join(str(c) for c in classes)))
        for npc_id, (x, y, z) in entry["shops"]:
            lines.append('\t\t<shop npcId="%d" x="%d" y="%d" z="%d" />' % (npc_id, x, y, z))
        # Gatekeeper routes to other towns (a destination counts as a town when it lands near that town's arrival).
        hops = {}
        for npc_id, _pos in entry["gatekeepers"]:
            for (hx, hy, _hz, fee) in gatekeepers[npc_id].values():
                other = min(towns, key=lambda t: dist(towns[t]["arrival"], (hx, hy)))
                if other != town and dist(towns[other]["arrival"], (hx, hy)) <= 6000:
                    hops[other] = min(fee, hops.get(other, fee))
        for other in sorted(hops):
            lines.append('\t\t<route town="%s" fee="%d" />' % (other, hops[other]))
        lines.append("\t</town>")

    for name, min_x, max_x, min_y, max_y in ISLANDS:
        lines.append('\t<island name="%s" minX="%d" maxX="%d" minY="%d" maxY="%d" />' % (name.replace("'", "&apos;"), min_x, max_x, min_y, max_y))

    for name, race, center_dest, lo, hi in STARTER_ZONES:
        found = routes_to(center_dest)
        if not found:
            problems.append("starter zone %s: no gatekeeper route to %s" % (name, center_dest))
            continue
        cx, cy, cz, _fee = found[0][1]
        spots = pick_spots((cx, cy), spawns, npcs, lo, hi, STARTER_RADIUS)
        if not spots:
            problems.append("starter zone %s: no monster spawns found" % name)
            continue
        lines.append('\t<zone name="%s" minLevel="%d" maxLevel="%d" starterRace="%s">' % (name, lo, hi, race))
        for x, y, z in spots:
            lines.append('\t\t<spot x="%d" y="%d" z="%d" />' % (x, y, z))
        lines.extend(monster_lines(zone_monsters((cx, cy), spawns, npcs, lo, hi, STARTER_RADIUS)))
        lines.append("\t</zone>")

    for name, lo, hi in ZONES:
        found = routes_to(name)
        if not found:
            problems.append("zone %s: no gatekeeper route" % name)
            continue
        tx, ty, tz, _fee = found[0][1]
        if name in INSIDE:
            tx, ty, tz = INSIDE[name]
            found = [(town, (tx, ty, tz, fee)) for town, (_x, _y, _z, fee) in found]
        spots = pick_spots((tx, ty), spawns, npcs, lo, hi, SPOT_RADIUS)
        if not spots:
            problems.append("zone %s: no monster spawns in its level range" % name)
            continue
        monsters = zone_monsters((tx, ty), spawns, npcs, lo, hi, SPOT_RADIUS)
        # The monsters' average level, weighted by spawn count: bots move on once they are more than 5 levels above it,
        # where the monsters' drops start to fade (FPC-301).
        mob_level = sum(npcs[npc_id][0] * count for npc_id, count in monsters.items()) / max(1, sum(monsters.values()))
        lines.append('\t<zone name="%s" minLevel="%d" maxLevel="%d"%s>' % (name.replace("'", "&apos;"), lo, hi, (' mobLevel="%.1f"' % mob_level) if monsters else ""))
        for town, (x, y, z, fee) in sorted(found, key=lambda f: f[1][3]):
            lines.append('\t\t<teleport town="%s" x="%d" y="%d" z="%d" fee="%d" />' % (town, x, y, z, fee))
        for x, y, z in spots:
            lines.append('\t\t<spot x="%d" y="%d" z="%d" />' % (x, y, z))
        lines.extend(monster_lines(monsters))
        lines.append("\t</zone>")
    lines.extend(signs)
    problems.extend(signs_problems)
    lines.append("</zones>")

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\n".join(lines) + "\n")
    print("Wrote %s: %d towns, %d zones." % (os.path.relpath(OUT, ROOT), len(towns), sum(1 for l in lines if l.startswith("\t<zone "))))
    for problem in problems:
        print("  skipped: " + problem)
    return 0


if __name__ == "__main__":
    sys.exit(main())
