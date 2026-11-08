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
    ("Dark Forest", 9, 13),
    ("Talking Island, Western Territory (Northern Area)", 11, 15),
    ("Singing Waterfall", 11, 16),
    ("Elven Forest", 10, 15),
    ("Elven Fortress", 10, 14),
    ("Swampland", 12, 16),
    ("The Immortal Plateau", 11, 15),
    ("Frozen Waterfall", 13, 17),
    ("Abandoned Coal Mines", 11, 17),
    ("Western Mining Zone (Central Shore)", 12, 16),
    ("Fellmere Harvesting Grounds", 14, 18),
    ("Elven Ruins", 15, 20),
    # 15 to 25
    ("Eastern Mining Zone (Northeastern Shore)", 17, 21),
    ("Neutral Zone", 17, 21),
    ("Cave of Trials", 17, 22),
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
    ("Wastelands", 23, 28),
    ("Orc Barracks", 24, 30),
    ("Forgotten Temple", 26, 30),
    ("Fortress of Resistance", 26, 31),
    ("Windy Hill", 27, 31),
    ("Crypts of Disgrace", 28, 33),
    ("The Ant Nest", 28, 35),
    ("Breka's Stronghold", 29, 35),
    ("Red Rock Ridge", 31, 35),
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
    ("Antharas' Lair", 58, 63),
    ("Valley of Saints", 60, 64),
    ("Forest of the Dead", 62, 68),
    ("Ancient Battleground", 62, 66),
    ("Tower of Insolence", 64, 73),
    ("Swamp of Screams", 66, 70),
    ("Wild Beast Pastures", 66, 70),
    ("Wall of Argos", 67, 71),
    ("Blazing Swamp", 70, 75),
    ("Hot Springs", 72, 76),
    ("Ketra Orc Outpost", 72, 80),
    ("Varka Silenos Stronghold", 76, 80),
    ("Monastery of Silence", 78, 80),
]

# Seven Signs dungeons (data/spawns/Catacombs, data/spawns/SevenSigns) are not open hunting grounds: their monsters never count for a zone.
# shortcut: these two older zones still list the dungeon monsters that stand within reach of them (50 of Forest of Mirrors' 61), kept so
# their combat rows do not change; drop them from this tuple, re-run the generators and re-sim when the owner decides.
SEVEN_SIGNS_KEPT = ("Forest of Mirrors", "Fields of Massacre")

# Zones whose landing point is too thin to be the ground: the center moves to the densest spot of the zone's monsters within this
# reach of the landing (the gatekeeper still drops the bot at the landing and it walks from there).
RECENTER = {"Wastelands": 12000}

# Hunting grounds with no gatekeeper destination of their own. Players reach them on foot from a normal gatekeeper destination or a
# town (the Noblesse list only adds direct hops), so a bot takes that gatekeeper and walks the real distance, as it does from the
# landing point of any zone. (zone name, destination that gives the center, min level, max level, min z, max z, entry destination)
# - the center is that destination's own coordinates in data/teleporters (normal or Noblesse list), so nothing is typed by hand;
# - min z / max z (or None) keep one floor of a stacked place (the Tower of Insolence is the same spot on every floor);
# - the entry is the normal destination nearest the center on the same land when None, and an exact name when a name is given.
AREAS = [
    # Early levels
    ("Altar of Rites", "Altar of Rites", 11, 18, None, None, None),
    ("School of Dark Arts (Upper Floors)", "Center of the School of Dark Arts", 10, 14, None, None, None),
    ("School of Dark Arts (Lower Floors)", "Center of the School of Dark Arts", 18, 22, None, None, None),
    ("Evil Hunting Grounds", "Evil Hunting Grounds", 16, 20, None, None, None),
    # 25 to 40
    ("Execution Ground", "Execution Ground", 28, 35, None, None, None),
    ("Floran Agricultural Area", "Floran Agricultural Area", 30, 35, None, None, None),
    ("Gorgon Flower Garden", "Gorgon Flower Garden", 33, 36, None, None, None),
    ("Cruma Tower (Lower Floors)", "Cruma Tower - Second Floor", 29, 35, None, None, None),
    ("Forgotten Temple, Center", "Center of the Forgotten Temple", 31, 33, None, None, None),
    ("Death Pass", "Death Pass", 35, 38, None, None, "Dragon Valley"),
    ("Field of Silence (Western Section)", "Field of Silence (Western Section)", 36, 38, None, None, None),
    ("Field of Whispers (Eastern Section)", "Field of Whispers (Eastern Section)", 36, 38, None, None, None),
    ("Sky Wagon Relic", "Sky Wagon Relic", 38, 40, None, None, None),
    # 40 to 60
    ("Alligator Island, Center", "The Center of Alligator Island", 41, 45, None, None, None),
    ("Timak Outpost", "Timak Outpost", 41, 45, None, None, None),
    ("Hunters Valley", "Hunters Valley", 43, 45, None, None, None),
    ("Plains of Glory", "Plains of Glory", 45, 47, None, None, None),
    ("Forest of Evil", "Forest of Evil", 45, 48, -4000, None, None),
    ("War-Torn Plains", "War-Torn Plains", 48, 50, None, None, None),
    ("Garden of Eva (Upper Levels)", "Garden of Eva - 2nd level", 40, 45, None, None, None),
    ("Garden of Eva (Lower Levels)", "Garden of Eva - 5th level", 45, 50, None, None, None),
    ("Cruma Tower (Upper Floors)", "Cruma Tower - First Floor", 46, 50, None, None, None),
    ("Enchanted Valley, Center", "The Center of the Enchanted Valley", 48, 55, None, None, None),
    ("Forest of Mirrors, Center", "The Center of the Forest of Mirrors", 50, 55, None, None, None),
    ("Giant's Cave Entrance", "Entrance to The Giant's Cave", 55, 60, None, None, None),
    ("Dragon Valley", "The Center of Dragon Valley", 57, 60, None, None, None),
    # 60 to 80
    ("Tower of Insolence (Lower Floors)", "Tower of Insolence, 3rd Floor", 60, 62, None, -3500, None),
    ("Antharas' Lair (1st Level)", "Antharas' Lair - 1st Level", 63, 69, None, None, None),
    ("Valley of Saints, Center", "The Center of the Valley of Saints", 61, 65, None, None, None),
    ("Devil's Pass", "Devil's Pass", 65, 69, None, None, None),
    ("Garden of Wild Beasts", "Garden of Wild Beasts", 69, 71, None, None, None),
    ("Antharas' Lair (2nd Level)", "Antharas' Lair - 2nd Level", 69, 72, None, None, None),
    ("Cursed Village", "Cursed Village", 69, 73, None, None, None),
    ("Shrine of Loyalty", "Shrine of Loyalty", 70, 75, None, None, None),
    ("Wall of Argos, Center", "The Center of the Wall of Argos", 70, 75, None, None, None),
    ("Tower of Insolence (Upper Floors)", "Tower of Insolence, 13th Floor", 73, 77, 5000, None, None),
    ("Antharas' Lair (Heart)", "The Heart of Antharas' Lair", 73, 77, None, None, None),
    ("Imperial Tomb", "Imperial Tomb", 79, 80, None, -5000, None),
    ("Forge of the Gods", "Forge of the Gods - Lower Level", 78, 80, None, None, None),
    ("Ketra Orc Village", "Ketra Orc Village", 78, 80, None, None, None),
    ("Varka Silenos Village", "Varka Silenos Village", 78, 80, None, None, None),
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


def load_spawns(npcs):
    """Every spawn as (npc id, x, y, z, count). Territory spawns use the territory centroid."""
    out = []
    for path in glob.glob(os.path.join(DATA, "spawns", "**", "*.xml"), recursive=True):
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


def load_destinations():
    """destination name -> (x, y, z) for every gatekeeper destination, the normal list first and then the Noblesse list."""
    normal, noble = {}, {}
    for path in glob.glob(os.path.join(DATA, "teleporters", "town", "*.xml")):
        for teleport in ET.parse(path).getroot().iter("teleport"):
            for loc in teleport.iter("location"):
                point = (int(loc.get("x")), int(loc.get("y")), int(loc.get("z")))
                if teleport.get("type") == "NORMAL" and loc.get("feeId") in (None, "57"):
                    normal.setdefault(loc.get("name"), point)
                elif teleport.get("type") == "NOBLES_ADENA":
                    noble.setdefault(loc.get("name"), point)
    return {**noble, **normal}


def land_of(point):
    """The island a point lies on (ISLANDS), or None for the mainland."""
    for name, min_x, max_x, min_y, max_y in ISLANDS:
        if min_x <= point[0] <= max_x and min_y <= point[1] <= max_y:
            return name
    return None


def seven_signs_only(spawns_dir=None):
    """Monster ids that spawn only in the Seven Signs dungeons (Catacombs and SevenSigns spawn folders)."""
    dungeon, open_world = set(), set()
    for path in glob.glob(os.path.join(spawns_dir or os.path.join(DATA, "spawns"), "**", "*.xml"), recursive=True):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        ids = {int(npc.get("id")) for npc in root.iter("npc")}
        (dungeon if os.path.basename(os.path.dirname(path)) in ("Catacombs", "SevenSigns") else open_world).update(ids)
    return dungeon - open_world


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
    dungeon_ids = seven_signs_only()
    open_spawns = [s for s in spawns if s[0] not in dungeon_ids]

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

    def emit_zone(name, lo, hi, found, center, zone_spawns):
        """One <zone>: the teleports in found, and spots and monsters around center. Returns the zone's spot and spawn counts."""
        spots = pick_spots(center, zone_spawns, npcs, lo, hi, SPOT_RADIUS)
        if not spots:
            problems.append("zone %s: no monster spawns in its level range" % name)
            return None
        monsters = zone_monsters(center, zone_spawns, npcs, lo, hi, SPOT_RADIUS)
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
        return len(spots), sum(monsters.values())

    for name, lo, hi in ZONES:
        found = routes_to(name)
        if not found:
            problems.append("zone %s: no gatekeeper route" % name)
            continue
        tx, ty, tz, _fee = found[0][1]
        if name in INSIDE:
            tx, ty, tz = INSIDE[name]
            found = [(town, (tx, ty, tz, fee)) for town, (_x, _y, _z, fee) in found]
        zone_spawns = spawns if name in SEVEN_SIGNS_KEPT else open_spawns
        center = (tx, ty)
        if name in RECENTER:
            near = [(x, y) for _id, x, y, _z, _c in zone_spawns if dist((x, y), center) <= RECENTER[name] and (lo - LEVEL_SLACK) <= npcs[_id][0] <= (hi + LEVEL_SLACK) and npcs[_id][1] == "Monster"]
            if near:
                center = max(near, key=lambda p: sum(count for _i, x, y, _z, count in zone_spawns if dist((x, y), p) <= SPOT_RADIUS and (lo - LEVEL_SLACK) <= npcs[_i][0] <= (hi + LEVEL_SLACK) and npcs[_i][1] == "Monster"))
        emit_zone(name, lo, hi, found, center, zone_spawns)

    destinations = load_destinations()
    for name, centre_dest, lo, hi, z_min, z_max, entry in AREAS:
        if centre_dest not in destinations:
            problems.append("area %s: no destination called %s" % (name, centre_dest))
            continue
        cx, cy, _cz = destinations[centre_dest]
        if entry is None:
            reachable = [d for d in {d for r in gatekeepers.values() for d in r} if routes_to(d) and d in destinations and land_of(destinations[d]) == land_of((cx, cy))]
            entry = min(reachable, key=lambda d: dist(destinations[d], (cx, cy)))
        found = routes_to(entry)
        if not found:
            problems.append("area %s: no gatekeeper route to %s" % (name, entry))
            continue
        area_spawns = [sp for sp in open_spawns if (z_min is None or sp[3] >= z_min) and (z_max is None or sp[3] <= z_max)]
        done = emit_zone(name, lo, hi, found, (cx, cy), area_spawns)
        if done:
            print("  area %-44s enter %-28s walk %6d  spots %d  spawns %d" % (name, entry, dist(found[0][1][:2], (cx, cy)), done[0], done[1]))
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
