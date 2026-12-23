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

Sub-zones: a hunting ground is not one blob. Its monster spawns are clustered (see "Sub-zones" below) and every part becomes a
normal zone named "Ground: part" with its own level band, monsters, spots and capacity, so the bots judge where to hunt per part.
A ground that clusters into one part stays one zone under its own name. The `ground` attribute names the parent. OVERRIDES holds the
maintainer's decisions (merge, split, rename, drop, keep separate), which survive regeneration. The tool also writes
tools/zone_review/parts.json, which tools/zone_review/build_zone_review.py turns into the review page.

Edit ZONES to change which zones bots use or their level ranges, then re-run:

    cd "L2J_Mobius_CT_0_Interlude github"
    python3 tools/build_living_zones.py
"""

import functools
import glob
import heapq
import json
import math
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "dist", "game", "data")
OUT = os.path.join(ROOT, "dist", "game", "modules", "living-population", "data", "zones.xml")
REVIEW_JSON = os.path.join(ROOT, "tools", "zone_review", "parts.json")
# The control panel's Population map saves its edits here as well as into zones.xml / quest_places.xml; this tool and
# build_living_quests.py apply them on every run, after OVERRIDES, so a rebuild keeps them (apply_map_edits, apply_place_edits).
MAP_EDITS = os.path.join(os.path.dirname(OUT), "map_edits.json")

SCROLL_OF_ESCAPE = 736
SPOT_RADIUS = 6000  # how far from the teleport point a monster spawn may be to count as part of the zone
STARTER_RADIUS = 16000
MAX_SPOTS = 8
LEVEL_SLACK = 2  # a spawn counts when its level is within the zone range widened by this

# Sub-zones. A ground's spawns (the same ones that used to make the one zone) are split into areas, numbered by walk order from the
# ground's entry ("Dragon Valley: Area 1" is the nearest). The strongest sign of a new area is a change in what spawns, so the rule is:
#  1. SEEDS: spawns are binned into CELL x CELL map cells, one set per height band (Z_BAND), a cave under a field is another set;
#  2. MERGE: neighbouring groups are joined, most alike first, while all of these hold:
#       - neighbours: some pair of their spawns lies within MERGE_GAP on the map and within Z_LINK in height (a different floor or
#         cave interior is not a neighbour however close it is on the map, and a larger gap is not either: that is a distance split),
#       - the same mix: the monster mixes (each counting the spawns within HALO of the group too, so a mosaic of single-monster cells in
#         one field reads as one mix) overlap by at least MIX_SAME, where overlap = the sum over monster kinds (npc ids) of the
#         smaller of the two spawn-weighted shares (1 = identical mix, 0 = nothing in common),
#       - no level step: the groups' average monster levels differ by less than LEVEL_STEP,
#       - the merged group is no wider than MAX_SPAN (past that the ground splits by distance alone).
#     A change of mix or a level step is a boundary even when the spawns touch; the same mix and level merge across a small gap.
#     The merged group's mix is recomputed from all its spawns after each join.
#  3. THIN areas stay: an area with few spawns that differs in mix or level from its neighbours is its own zone (the owner would rather a
#     bot never pick a poor place than never consider it); the chooser scores it low on its own exp, capacity and risk. The review page
#     flags areas under MIN_PART (10) spawns.
# An area's level band is the ground's band clipped to the area's own monsters (spawn-weighted 10th to 90th percentile of their
# levels), at least MIN_BAND levels wide. One area: the ground keeps its own name and band.
CELL = 2000
HALO = 2000
Z_BAND = 700
Z_LINK = 600
MERGE_GAP = 3000
MIX_SAME = 0.5
LEVEL_STEP = 3
MAX_SPAN = 9000
MIN_PART = 10  # the review page calls an area thin under this many spawns (nothing is folded or dropped for it)
MIN_BAND = 3
# A bot lands at the gatekeeper's point and walks to the area in a straight line; no route data here says what lies between. An area
# farther than this from its landing is warned about when the catalog is built and listed on the review page. Never capped or dropped:
# the owner wants every ground considered.
# shortcut: straight-line walk-in, no route data; upgrade to a pathing check (or a nearer landing) when a bot is seen stuck on a long walk.
LONG_WALK = 25000

# The maintainer's decisions about sub-zones, applied after the automatic split, in order, and kept across regenerations. Each entry is
# a dict with "ground" (the ground's name in ZONES or AREAS), an "action" and, for most, "part": the part's automatic name as the review
# page shows it ("Cruma Tower: Area 2") or its number there ("#2"; these automatic numbers are the walk order before any override). An entry with "proposed": True is NOT applied: it is a suggestion the
# review page and the report show for the owner to accept (delete the key) or discard. Actions:
#   {"ground": G, "action": "whole"}                              keep the ground as one zone (no split)
#   {"ground": G, "action": "merge", "parts": ["#1", "#3"]}       join parts into one
#   {"ground": G, "action": "split", "part": "#2", "monsters": [[npc ids], [npc ids]]}   cut a part by monster ids (leftovers stay one part)
#   {"ground": G, "action": "drop", "part": "#4"}                 bots do not hunt this part (its spawns leave the catalog)
#   {"ground": G, "action": "rename", "part": "#1", "name": "Ruins"}   the zone becomes "G: Ruins" instead of "G: Area 2"
#   {"ground": G, "action": "describe", "part": "#2", "text": "past the first rock pillars"}   a short description of the area, shown on
#       the review page and kept in zones.xml (description="...") for the bot decision log
#   {"ground": G, "action": "keep_separate", "area": (name, destination, min level, max level, min z, max z, entry), "recenter": 12000}
#       adds an AREAS entry (G is the ground it was merged into or skipped next to); "recenter" (optional) moves the center to the densest
#       spot of its monsters within that reach of the destination, as RECENTER does for a thin landing
OVERRIDES = [
    # Accepted by the owner ("I'd rather be overly thorough and bots just never take a place because it sucks rather than it never being
    # considered"): every real hunting place stays in the catalog, thin or not. Centers whose spawns no ground holds:
    {"ground": "Abandoned Coal Mines", "action": "keep_separate", "area": ("Abandoned Coal Mines, Center", "The Center of the Abandoned Coal Mines", 11, 17, None, None, None)},
    {"ground": "Mithril Mines", "action": "keep_separate", "area": ("Mithril Mines, Center", "The Center of the Mithril Mines", 20, 25, None, None, None)},
    {"ground": "Neutral Zone", "action": "keep_separate", "area": ("Neutral Zone, Center", "The Center of the Neutral Zone", 17, 21, None, None, None)},
    {"ground": "Hot Springs", "action": "keep_separate", "area": ("Hot Springs, Center", "The Center of the Hot Springs", 72, 76, None, None, None)},
    {"ground": "Cursed Village", "action": "keep_separate", "area": ("Forest of the Dead, Center", "The Center of the Forest of the Dead", 62, 68, None, None, None)},
    # Grounds a thin landing hid (centered on their monsters, as Dragon Valley and the Wastelands are):
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Anghel Waterfall", "Anghel Waterfall", 49, 53, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Cruma Marshlands", "The Center of the Cruma Marshlands", 25, 35, -5000, None, None)},
    {"ground": "Enchanted Valley, Center", "action": "keep_separate", "recenter": 12000, "area": ("Enchanted Valley, Northern Region", "Enchanted Valley, Northern Region", 40, 44, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Frozen Labyrinth", "Frozen Labyrinth", 50, 54, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Frost Lake", "Frost Lake", 50, 54, None, None, None)},
    {"ground": "Imperial Tomb", "action": "keep_separate", "recenter": 12000, "area": ("Imperial Tomb (Outer Part)", "Imperial Tomb", 74, 78, -4999, None, None)},
    # Every other gatekeeper destination with monsters in no ground (levels: the busiest 5 levels there; not towns, arenas or the Four Sepulchers):
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Stakato Nest", "Stakato Nest", 74, 78, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Dark Forest, Center", "The Center of the Dark Forest", 6, 10, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Wastelands, Western Region", "Wastelands, Western Region", 27, 31, None, None, None)},
    {"ground": "Forge of the Gods", "action": "keep_separate", "recenter": 12000, "area": ("Forge of the Gods, Top Level", "Forge of the Gods - Top Level", 74, 78, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Gorgon's Flower Garden", "Gorgon's Flower Garden", 29, 33, None, None, None)},
    {"ground": "The Immortal Plateau", "action": "keep_separate", "recenter": 12000, "area": ("Immortal Plateau, Northern Region", "Immortal Plateau, Northern Region", 8, 12, None, None, None)},
    {"ground": "Tower of Insolence", "action": "keep_separate", "recenter": 12000, "area": ("Tower of Insolence (Middle Floors)", "Tower of Insolence, 7th Floor", 65, 69, -3499, 4999, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Antharas' Lair, Magic Force Field Bridge", "Antharas' Lair - Magic Force Field Bridge", 64, 68, None, None, None)},
    {"ground": "Death Pass", "action": "keep_separate", "recenter": 12000, "area": ("Dragon Valley Entrance", "Dragon Valley", 31, 35, None, None, None)},
    {"ground": "Garden of Eva (Lower Levels)", "action": "keep_separate", "recenter": 12000, "area": ("Garden of Eva (3rd Level)", "Garden of Eva - 3rd Level", 44, 48, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Inside the Garden of Eva", "Inside the Garden of Eva", 42, 46, None, None, None)},
    {"ground": None, "action": "keep_separate", "recenter": 12000, "area": ("Giran Territory", "Giran Territory", 44, 48, None, None, None)},
]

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

# Grounds walked in from a town instead of their landing (FPC-768): the walk from the nearest gatekeeper landing crosses ground far above the
# zone's level (Execution Ground from the Tanor Canyon landing: 72 hot bot deaths to level 47-50 monsters in one night) or goes the long way
# round (Gorgon's Flower Garden from Hardin's Academy: a 99,000 walk for 26,000 straight, stuck at a cliff on the way). The zone keeps its
# teleports; the town is written as its walkFrom attribute and the bots walk from there (ZoneChooser.cheapest).
WALK_FROM = {"Execution Ground": "Dion", "Gorgon Flower Garden": "Giran", "Gorgon's Flower Garden": "Giran"}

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

# Small grounds of their own at the real spawns of quest monsters that no ground above holds (or holds at other levels): (name, npc ids). The
# center is the spawn point with most of them around it, the band is their own level (MIN_BAND wide), the entry is the nearest normal
# destination on the same land (walked in from, like AREAS), and questMin / questLast come from serve_quests as for any area. The quest
# builder fails when a quest monster would have to be placed more than QUEST_HELD from its spawns, so a monster missing here shows up there.
QUEST_AREAS = [
    ("Dark Elf Imp Fields", (20004, 20005)),  # Q265 levels 6-12; the Dark Elf newbie ground stops at 10 and takes no quest slack
    ("Dion Grizzly Plains", (20203,)),  # Q341, levels 20-25; nothing near the plains of Dion hunts at that level
    ("Kirunak's Hill", (27021,)),  # Q164 level 21-27
    ("Murtika's Lair", (27068,)),  # Q105 levels 10-16
    # The monsters the quest builder found more than QUEST_HELD from any zone that serves their quest levels (the newbie grounds that hold them stop at 10):
    ("Rakeclaw Imp Hills", (20311, 20312, 20319)),  # Q272, Q273
    ("Rakeclaw Chieftain Ridge", (20313,)),  # Q273
    ("Goblin Brigand Camp", (20322, 20447)),  # Q292, Q293
    ("Brigand Lieutenant Den", (20324, 20480)),  # Q108, Q292
    ("Goblin Snooper Trail", (20327, 20446, 20448)),  # Q292, Q293
    ("Kaboo Orc Hills", (20468, 20469, 20470)),  # Q260
    ("Plague Zombie Grounds", (27017,)),  # Q159
    ("Spirit of Mirrors Shrine", (27005,)),  # Q104
    ("Baranka's Messenger Spot", (27041,)),  # Q107
    ("Kracha's Camp", (27060,)),  # Q105
    ("Batoh and Roko's Camp", (27061, 27065)),  # Q105
    ("Turel's Camp", (27064,)),  # Q105
    ("Kamut's Camp", (27067,)),  # Q105
]

# Destinations an earlier pass left out of the catalog, which the review page shows again for the owner to judge: merged into another
# ground as a near-duplicate, or skipped as too thin. (label, kind, destination name, min z, max z, min level, max level, ground it was
# merged into or None, note). Levels None: the best 5-level window of the monsters there is used. A line here only adds the entry to
# the review page; to make one a zone, add a "keep_separate" entry to OVERRIDES. The earlier pass did not record its reasons in the
# repo, so the note says only what was decided.
MERGE_REVIEW = [
    ("Abandoned Coal Mines, center", "merged", "The Center of the Abandoned Coal Mines", None, None, 11, 17, "Abandoned Coal Mines", "Center point merged into the ground's own gatekeeper point."),
    ("Mithril Mines, center", "merged", "The Center of the Mithril Mines", None, None, 20, 25, "Mithril Mines", "Center point merged into the ground's own gatekeeper point."),
    ("Neutral Zone, center", "merged", "The Center of the Neutral Zone", None, None, 17, 21, "Neutral Zone", "Center point merged into the ground's own gatekeeper point."),
    ("Dark Forest, center", "merged", "The Center of the Dark Forest", None, None, 9, 13, "Dark Forest", "Center point merged into the ground's own gatekeeper point (same coordinates)."),
    ("Elven Ruins, center", "merged", "Center of the Elven Ruins", None, None, 15, 20, "Elven Ruins", "Center point merged into the ground's own entry."),
    ("Hot Springs, center", "merged", "The Center of the Hot Springs", None, None, 72, 76, "Hot Springs", "Center point merged into the ground's own gatekeeper point."),
    ("Forest of Evil Cavern", "merged", "Forest of Evil", None, -4000, 45, 48, "Ivory Tower", "The cavern below the Forest of Evil (z under -4000) merged into the Ivory Tower ground."),
    ("Forest of the Dead, center", "merged", "The Center of the Forest of the Dead", None, None, 62, 68, "Cursed Village", "Center merged into the Cursed Village ground."),
    ("Immortal Plateau, Northern Region", "merged", "Immortal Plateau, Northern Region", None, None, 11, 15, "The Immortal Plateau", "Northern region merged into the Immortal Plateau ground."),
    ("Forge of the Gods, Top Level", "merged", "Forge of the Gods - Top Level", None, None, 78, 80, "Forge of the Gods", "Top level merged into the Lower Level ground."),
    ("Execution Ground, low band", "merged", "Execution Ground", None, None, 28, 31, "Execution Ground", "Execution Ground's two level bands kept as one ground (this is the low half of 28-35)."),
    ("Execution Ground, high band", "merged", "Execution Ground", None, None, 32, 35, "Execution Ground", "Execution Ground's two level bands kept as one ground (this is the high half of 28-35)."),
    ("Imperial Tomb, outer part", "skipped", "Imperial Tomb", -5000, None, None, None, "Imperial Tomb", "Skipped as thin: the part of the Imperial Tomb above z -5000 (the zone keeps z -5000 and below)."),
    ("Anghel Waterfall", "skipped", "Anghel Waterfall", None, None, None, None, None, "Skipped as thin."),
    ("Frost Lake", "skipped", "Frost Lake", None, None, None, None, None, "Skipped as thin."),
    ("Cruma Marshlands", "skipped", "The Center of the Cruma Marshlands", None, None, None, None, None, "Skipped as thin (its gatekeeper landing holds 1 spawn; the Marshlands' own center point, used as the center, holds 82)."),
    ("Enchanted Valley, Northern Region", "skipped", "Enchanted Valley, Northern Region", None, None, None, None, "Enchanted Valley, Center", "Skipped as thin (its gatekeeper point is the entry of Enchanted Valley, Center)."),
    ("Frozen Labyrinth", "skipped", "Frozen Labyrinth", None, None, None, None, None, "Skipped as thin."),
]
REVIEW_SHARE = 0.30  # a merged entry is proposed as its own zone when at least MIN_PART of its spawns, and this share of them, are in no ground of the catalog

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

# Dungeons under the surface in the same x and y (FPC-488): a box in x/y and the band in z that holds the floors, read
# off the geodata by flooding the dungeon floor from a monster spawn. Every rock or wall point of these dungeons has only
# the surface above in the geodata (the sea floor at -4672 over the Elven Ruins, the land at -3248 or higher over the
# Elven Fortress dungeon), so a character or monster that clips into a wall lands up there. Bots are walked and placed
# back into the band, and the dungeon's monsters are sent back to their spawn when they end up above it.
UNDERGROUNDS = [
    # name, min x, max x, min y, max y, min z, max z
    ("Elven Ruins", 41100, 49900, 242500, 249900, -6900, -5800),  # floors -6656 to -5960, sea floor -4672 above
    ("Elven Fortress", 11100, 27350, 74400, 82450, -4600, -3600),  # floors -4416 to -3856, land -3248 and up above
]


# A hunting spot more than GEO_LIMIT off the only ground the server's geodata has at its x/y takes that ground as its z: some
# datapack spawn rows are typos (Windmill Hill's Vuku Orc Fighter at z -35924 on ground -3600) or sit under the ground, where no
# bot can stand. On a single-layer cell GeoEngine.getHeight answers that layer (for any z on a flat or complex block). A stacked
# cell (cave under a field, mine floors) keeps the spawn's z: it may be a wall point between floors, the nearest layer another floor.
GEO_LIMIT = 500
_geo_regions = {}


def geo_layers(x, y):
    """(block type, ground heights) the server's geodata (data/geodata/<rx>_<ry>.l2j, read as GeoEngine's Region and *Block
    classes) has at x/y; None where it has no file. Refuses a file that is not L2J geodata, never guesses."""
    gx, gy = (x + 655360) // 16, (y + 589824) // 16  # GeoEngine.WORLD_MIN_X / WORLD_MIN_Y, 16 world units a cell
    key = (gx // 2048, gy // 2048)
    if key not in _geo_regions:
        path = os.path.join(DATA, "geodata", "%d_%d.l2j" % key)
        _geo_regions[key] = None
        if os.path.isfile(path):
            data, blocks, pos = open(path, "rb").read(), [], 0
            for _ in range(65536):  # 256 x 256 blocks: type 0 flat, 1 complex (64 cells), 2 multilayer (64 cells of 1..125 layers)
                if pos >= len(data) or data[pos] > 2:
                    raise ValueError("%s: not L2J geodata at byte %d" % (path, pos))
                blocks.append((data[pos], pos + 1))
                pos += 1
                if data[pos - 1] == 0:
                    pos += 2
                elif data[pos - 1] == 1:
                    pos += 128
                else:
                    for _cell in range(64):
                        if pos >= len(data) or not 1 <= data[pos] <= 125:
                            raise ValueError("%s: bad layer count at byte %d" % (path, pos))
                        pos += 1 + 2 * data[pos]
            if pos != len(data):
                raise ValueError("%s: size does not match its blocks" % path)
            _geo_regions[key] = (data, blocks)
    if _geo_regions[key] is None:
        return None
    data, blocks = _geo_regions[key]
    kind, pos = blocks[((gx // 8) % 256) * 256 + (gy // 8) % 256]
    cell = (gx % 8) * 8 + gy % 8
    height = lambda p: (int.from_bytes(data[p:p + 2], "little", signed=True) & ~0xF) >> 1  # (short) (data & 0x0FFF0) >> 1
    if kind == 0:
        return kind, [int.from_bytes(data[pos:pos + 2], "little", signed=True)]
    if kind == 1:
        return kind, [height(pos + 2 * cell)]
    for _ in range(cell):
        pos += 1 + 2 * data[pos]
    return kind, [height(p) for p in range(pos + 1, pos + 1 + 2 * data[pos], 2)]


def on_ground(x, y, z):
    """A spot's z: the geodata ground when that is the cell's only layer and z is more than GEO_LIMIT off it. Not inside the
    UNDERGROUNDS: their wall points have only the surface above in the geodata."""
    if any(a <= x <= b and c <= y <= d and lo <= z <= hi for _n, a, b, c, d, lo, hi in UNDERGROUNDS):
        return z
    found = geo_layers(x, y)
    if found is None or len(found[1]) != 1:
        return z
    kind, (ground,) = found
    if kind == 2 and ground - z > 1000:
        return z  # GeoEngine.getHeight keeps z under a lone layer over 1000 above it: a dungeon's wall point (Antharas' Lair)
    return ground if abs(ground - z) > GEO_LIMIT else z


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


# Monsters a script kills as they spawn: scenery bodies, nothing to hunt (npc id -> why).
DEAD_ON_SPAWN = {
    18119: "Corpse of Deadman: data/scripts/ai/others/WastedCorpse.java kills it on spawn (retail wasted_corpse)",
}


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
                if (npc_id not in npcs) or (npc_id in DEAD_ON_SPAWN):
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


def smith_ids():
    """Blacksmiths that augment: NPCs whose own dialog (data/html/trainer/<npc id>.htm) links the augmentation page."""
    ids = set()
    for path in glob.glob(os.path.join(DATA, "html", "trainer", "*.htm")):
        name = os.path.basename(path)
        if re.fullmatch(r"\d+\.htm", name) and "common/augmentation_01.htm" in open(path, encoding="utf-8").read():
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


def candidates(center, spawns, npcs, lo, hi, radius):
    """The monster spawns of a ground as (x, y, z, npc id, count, monster level): level inside the band widened by LEVEL_SLACK, within radius of center."""
    out = []
    for npc_id, x, y, z, count in spawns:
        level, kind, _name = npcs[npc_id]
        if kind == "Monster" and (lo - LEVEL_SLACK) <= level <= (hi + LEVEL_SLACK) and dist((x, y), center) <= radius:
            out.append((x, y, z, npc_id, count, level))
    return out


def densest(center, reach_, spawns, npcs, lo, hi):
    """The spawn point within reach_ of center with the most monsters (of the band) within SPOT_RADIUS of it: where a thin landing's ground really is."""
    near = [(p[0], p[1]) for p in candidates(center, spawns, npcs, lo, hi, reach_)]
    if not near:
        return center
    return max(near, key=lambda c: spawn_count(candidates(c, spawns, npcs, lo, hi, SPOT_RADIUS)))


def pick_from(points, center):
    """Up to MAX_SPOTS of the points (x, y, z, ...), spread out (farthest-point sampling), the one nearest center first."""
    pool = sorted(((p[0], p[1], p[2]) for p in points), key=lambda p: dist(p, center))
    if not pool:
        return []
    chosen = [pool[0]]
    while len(chosen) < MAX_SPOTS:
        best = max(pool, key=lambda p: min(dist(p, c) for c in chosen))
        if min(dist(best, c) for c in chosen) < 400:
            break
        chosen.append(best)
    return chosen


# Spawn points never used as a hunting spot (x, y): a lone small spawn the pick took for its place, where a bot that walks in
# finds next to nothing. Only that spot goes; the pick is otherwise unchanged.
SKIP_SPOTS = {
    (1740, 22546),  # FPC-470: Dark Elf Village newbie grounds, 3 Imps far from the rest; nearest spot to the village, so walk-ins hunted it dry
}


def pick_spots(center, spawns, npcs, lo, hi, radius):
    """Up to MAX_SPOTS monster spawn points near center whose level fits, spread out (farthest-point sampling)."""
    spots = pick_from(candidates(center, spawns, npcs, lo, hi, radius), center)
    return [s for s in spots if (s[0], s[1]) not in SKIP_SPOTS] or spots


def spawn_count(points):
    return sum(p[4] for p in points)


def mean_level(points):
    return sum(p[5] * p[4] for p in points) / max(1, spawn_count(points))


def mix_of(points):
    """The spawn-weighted share of each monster kind (npc id) in the points."""
    total = max(1, spawn_count(points))
    shares = {}
    for p in points:
        shares[p[3]] = shares.get(p[3], 0.0) + p[4] / total
    return shares


def overlap(a, b):
    """How alike two monster mixes are: the sum over kinds of the smaller share (1 = the same mix, 0 = nothing in common)."""
    return sum(min(share, b[kind]) for kind, share in a.items() if kind in b)


def reach(a, b):
    """(closest, widest) distance between two point groups on the map; closest counts only pairs within Z_LINK in height (None when no pair is)."""
    near, wide = None, 0.0
    for p in a:
        for q in b:
            d = dist(p, q)
            wide = max(wide, d)
            if abs(p[2] - q[2]) <= Z_LINK and (near is None or d < near):
                near = d
    return near, wide


def gap(a, b):
    """The closest the two groups come on the map, ignoring height."""
    return min(dist(p, q) for p in a for q in b)


def diameter(points):
    return max((dist(p, q) for p in points for q in points), default=0.0)


def split_points(points):
    """The automatic split of a ground's points into areas (lists of points), in no particular order (see "Sub-zones" above)."""
    cells = {}
    for point in points:
        cells.setdefault((int(point[0] // CELL), int(point[1] // CELL), int(point[2] // Z_BAND)), []).append(point)
    groups = {i: pts for i, pts in enumerate(cells.values())}
    ids = list(groups)
    near, wide = {}, {}
    for i in ids:
        for j in ids:
            if i < j:
                near[(i, j)], wide[(i, j)] = reach(groups[i], groups[j])
    diam = {i: diameter(groups[i]) for i in ids}
    def halo_mix(group):
        # a group's mix counts the spawns within HALO of it too, so a mosaic of single-monster cells that share a field reads as one mix
        return mix_of([q for q in points if any(abs(q[0] - p[0]) <= HALO and abs(q[1] - p[1]) <= HALO and abs(q[2] - p[2]) <= Z_LINK for p in group)])

    mixes = {i: halo_mix(groups[i]) for i in ids}
    fresh = len(ids)

    def key(i, j):
        return (i, j) if i < j else (j, i)

    while True:
        best = None
        live = sorted(groups)
        for x, i in enumerate(live):
            for j in live[x + 1:]:
                n, w = near[key(i, j)], wide[key(i, j)]
                if n is None or n > MERGE_GAP or max(diam[i], diam[j], w) > MAX_SPAN:
                    continue
                if abs(mean_level(groups[i]) - mean_level(groups[j])) >= LEVEL_STEP:
                    continue
                alike = overlap(mixes[i], mixes[j])
                if alike >= MIX_SAME and (best is None or (alike, -n) > (best[0], -best[1])):
                    best = (alike, n, i, j)
        if best is None:
            break
        _alike, _n, i, j = best
        new, fresh = fresh, fresh + 1
        groups[new] = groups.pop(i) + groups.pop(j)
        mixes[new] = halo_mix(groups[new])
        diam[new] = max(diam.pop(i), diam.pop(j), wide[key(i, j)])
        for c in groups:
            if c == new:
                continue
            ni, nj = near[key(i, c)], near[key(j, c)]
            near[key(new, c)] = nj if ni is None else (ni if nj is None else min(ni, nj))
            wide[key(new, c)] = max(wide[key(i, c)], wide[key(j, c)])
        mixes.pop(i), mixes.pop(j)
    return list(groups.values())


def walk_key(part, landing):
    """Walk order from the entry: the closest a spawn of the area lies to the landing (in 500s, so areas at one distance go by level)."""
    return (int(min(math.sqrt((p[0] - landing[0]) ** 2 + (p[1] - landing[1]) ** 2 + (p[2] - landing[2]) ** 2) for p in part) // 500), mean_level(part))


def boundary(a, b):
    """Why two areas are separate, as (signals, overlap, level difference, gap): signals is a list of "distance", "height", "mix",
    "level" or "span" (they were alike and touching but the merged area would be wider than MAX_SPAN)."""
    n, w = reach(a, b)
    alike = overlap(mix_of(a), mix_of(b))
    step = abs(mean_level(a) - mean_level(b))
    signals = []
    if n is None or n > MERGE_GAP:
        signals.append("height" if gap(a, b) <= MERGE_GAP else "distance")
    else:
        if alike < MIX_SAME:
            signals.append("mix")
        if step >= LEVEL_STEP:
            signals.append("level")
        if not signals:
            signals.append("span")
    return signals, round(alike, 2), round(step, 1), int(gap(a, b))


def monster_counts(points):
    counts = {}
    for p in points:
        counts[p[3]] = counts.get(p[3], 0) + p[4]
    return counts


def centroid(points):
    total = max(1, spawn_count(points))
    return (sum(p[0] * p[4] for p in points) / total, sum(p[1] * p[4] for p in points) / total)


def direction(origin, point):
    """Compass word for point as seen from origin (north is the smaller y on this map), or "center" when it is close."""
    dx, dy = point[0] - origin[0], point[1] - origin[1]
    if math.hypot(dx, dy) < 1500:
        return "center"
    names = ["east", "south-east", "south", "south-west", "west", "north-west", "north", "north-east"]
    return names[int(round(math.atan2(dy, dx) / (math.pi / 4))) % 8]


def name_parts(parts, npcs, origin):
    """Part names: the main (most numerous) monster, or "monster, direction" when two parts share one."""
    mains = []
    for part in parts:
        counts = monster_counts(part)
        mains.append(npcs[max(counts, key=lambda k: (counts[k], -k))][2])
    names = [main if mains.count(main) == 1 else "%s, %s" % (main, direction(origin, centroid(part))) for part, main in zip(parts, mains)]
    for i, name in enumerate(names):
        if names.count(name) > 1:
            names[i] = "%s %d" % (name, names[:i + 1].count(name))
    return names


@functools.lru_cache(maxsize=None)
def quest_levels():
    """npc id -> (lowest, highest) level of the quests whose steps need that monster (data/quests.xml), so an area holding one keeps the levels it serves."""
    path = os.path.join(ROOT, "dist", "game", "modules", "living-population", "data", "quests.xml")
    found = {}
    for quest in ET.parse(path).getroot().iter("quest"):
        low, high = int(quest.get("minLevel")), int(quest.get("maxLevel"))
        for source in quest.iter("from"):
            old = found.get(int(source.get("npc")), (low, high))
            found[int(source.get("npc"))] = (min(old[0], low), max(old[1], high))
    return found


def serve_quests(band_lo, band_hi, mob_level, counts, quests):
    """The levels an area's quest monsters serve beyond its band: (questMin, questLast), 0 for none. The bot hunts a zone for a quest from 3 levels under its
    band (ColdLife.questHuntable) up to 5 over its monsters, so questMin is the quest's lowest level plus 3 and questLast its highest level, each written only
    when it reaches past the band. The band itself and the monsters' level stay as they are, so ordinary hunting is not widened; only the quest gate is."""
    ranges = [quests[npc] for npc in counts if npc in quests]
    if not ranges:
        return 0, 0
    low, high = min(r[0] for r in ranges), max(r[1] for r in ranges)
    last = int(mob_level + 5) if mob_level > 0 else band_hi + 4  # ZoneCatalog.Zone.lastLevel
    return (low + 3 if low + 3 < band_lo else 0), (high if high > last else 0)


QUEST_HELD = 6000  # a quest monster standing this close (on the map) and within Z_LINK in height to an area's spawns is part of the area, whatever its level


def held_quest_monsters(part, quest_spawns, counts):
    """npc id -> 1 for quest monsters that stand in the area though its level slack leaves them out of its monster list, so the area keeps their quests' levels."""
    held = {}
    for x, y, z, npc_id in quest_spawns:
        if npc_id not in counts and npc_id not in held and any(abs(p[2] - z) <= Z_LINK and (p[0] - x) ** 2 + (p[1] - y) ** 2 <= QUEST_HELD ** 2 for p in part):
            held[npc_id] = 1
    return held


def level_band(points, lo, hi):
    """A part's band: the ground's band clipped to the part's monster levels (weighted 10th to 90th percentile), MIN_BAND wide at least."""
    ordered = sorted((p[5], p[4]) for p in points)
    total = sum(count for _l, count in ordered)

    def percentile(share):
        running = 0
        for level, count in ordered:
            running += count
            if running >= share * total:
                return level
        return ordered[-1][0]

    a = min(hi, max(lo, percentile(0.10)))
    b = max(a, min(hi, max(lo, percentile(0.90))))
    grow_top = True
    while b - a + 1 < MIN_BAND and (b < hi or a > lo):
        if (grow_top and b < hi) or a <= lo:
            b += 1
        else:
            a -= 1
        grow_top = not grow_top
    return a, b


def capacity_of(spawns):
    """What ZoneChooser.capacityOf gives a zone of this many spawns (ZoneCapacity from module.ini, 16 when it cannot be read)."""
    setting = 16
    try:
        text = open(os.path.join(ROOT, "dist", "game", "modules", "living-population", "config", "module.ini"), encoding="utf-8").read()
        found = re.search(r"^ZoneCapacity\s*=\s*(\d+)", text, re.M)
        setting = int(found.group(1)) if found else 16
    except OSError:
        pass
    return setting if spawns <= 0 else max(3, min(setting, int(math.ceil(spawns / 2.0))))


def apply_overrides(ground, parts, problems, landing):
    """Apply the (not proposed) OVERRIDES of one ground to its automatic parts. Returns (parts, renames, describes): each part is {"points", "tags"},
    a tag being the part's automatic number "#n" (or "#n.k" after a split); renames are (part reference, new name); descriptions are
    (part reference, text). The result is in walk order from the landing."""
    parts = sorted(parts, key=lambda part: walk_key(part, landing))
    work = [{"points": part, "tags": {"#%d" % (i + 1)}} for i, part in enumerate(parts)]
    renames, describes = [], []
    for entry in OVERRIDES:
        if entry["ground"] != ground or entry.get("proposed"):
            continue
        action = entry["action"]

        def find(ref):
            hits = [w for w in work if ref in w["tags"]]
            if len(hits) != 1:
                problems.append("override on %s: %s matches %d parts" % (ground, ref, len(hits)))
                return None
            return hits[0]

        if action == "whole":
            work = [{"points": [p for w in work for p in w["points"]], "tags": set().union(*(w["tags"] for w in work))}]
        elif action == "merge":
            hits = [find(ref) for ref in entry["parts"]]
            if None in hits or len({id(h) for h in hits}) < 2:
                continue
            joined = {"points": [p for h in hits for p in h["points"]], "tags": set().union(*(h["tags"] for h in hits))}
            work = [w for w in work if all(w is not h for h in hits)] + [joined]
        elif action == "split":
            hit = find(entry["part"])
            if hit is None:
                continue
            base, kids, rest = sorted(hit["tags"])[0], [], list(hit["points"])
            for ids in entry["monsters"]:
                kid = [p for p in hit["points"] if p[3] in ids]
                rest = [p for p in rest if p[3] not in ids]
                if kid:
                    kids.append({"points": kid, "tags": {"%s.%d" % (base, len(kids) + 1)}})
            if rest:
                kids.append({"points": rest, "tags": {"%s.%d" % (base, len(kids) + 1)}})
            work = [w for w in work if w is not hit] + kids
        elif action == "drop":
            hit = find(entry["part"])
            if hit is not None:
                work = [w for w in work if w is not hit]
        elif action == "rename":
            renames.append((entry["part"], entry["name"]))
        elif action == "describe":
            describes.append((entry["part"], entry["text"]))
        elif action != "keep_separate":  # keep_separate adds an AREAS entry, see main()
            problems.append("override on %s: unknown action %s" % (ground, action))
    work.sort(key=lambda w: walk_key(w["points"], landing))
    return work, renames, describes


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
        out.append('\t<zone name="%s" minLevel="%d" maxLevel="%d" mobLevel="%.1f" ground="%s" signs="%s">' % (name, lo, hi, mob_level, name, kind))  # a dungeon is its own ground, never split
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
        if len(gone) == len(spots):
            return ""  # the whole area is the dungeon (a split ground's part on the dungeon's floor): it goes, the dungeon's own zone holds it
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

    head = re.sub(r'\t<zone name="[^"]*"[^>]*>.*?\t</zone>\n?', fix, head, flags=re.S)  # a match keeps its own newline; a dropped area takes it along
    # A ground that lost a whole area is numbered 1..n again, in the order its areas are listed.
    areas = re.findall(r'<zone name="([^"]*): Area (\d+)"', head)
    renames = {}
    for ground in dict.fromkeys(g for g, _n in areas):
        numbers = [n for g, n in areas if g == ground]
        renames.update({"%s: Area %s" % (ground, n): "%s: Area %d" % (ground, i + 1) for i, n in enumerate(numbers) if int(n) != i + 1})
    head = re.sub(r'<zone name="([^"]*)"', lambda m: '<zone name="%s"' % renames.get(m.group(1), m.group(1)), head)
    return head + tail


# ---- the Population map's edits (map_edits.json), the last layer of every build ----
# The panel (tools/l2admin/src/navlayers.js, bnavMergeEdits) writes:
#   {"renames": [[generated name, new name]], "deleted": [names], "zones": {name: {"attrs": {k: value or null}, "kids": {tag: [[[k, v]...]...]}}},
#    "added": {name: {"after": zone name or null, "attrs": [[k, v]...], "kids": {tag: [...]}}}, "hunts": {zone: [[npc, count]...]},
#    "givers": {generated quest id: {"attrs": [[k, v]...]} or null}}
# Applying it twice gives the same file as applying it once.
ZONE_KIDS = ("entrance", "teleport", "spot", "monster")
_ATTR = re.compile(r'([\w:.-]+)="([^"]*)"')


def load_map_edits(path=MAP_EDITS):
    if not os.path.exists(path):
        return {}
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def _decode(value):
    return re.sub(r"&(lt|gt|quot|apos|amp|#\d+|#x[0-9a-fA-F]+);", lambda m: {"lt": "<", "gt": ">", "quot": '"', "apos": "'", "amp": "&"}.get(m.group(1)) or
                  chr(int(m.group(1)[2:], 16) if m.group(1)[1] == "x" else int(m.group(1)[1:])), value)


def _encode(value):
    return str(value).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;").replace("'", "&apos;")


def _pairs(line):
    head = line.split(">", 1)[0]
    return [[k, _decode(v)] for k, v in _ATTR.findall(head)]


def _tag_line(indent, tag, pairs, self_closing):
    return indent + "<" + tag + "".join(' %s="%s"' % (k, _encode(v)) for k, v in pairs) + (" />" if self_closing else ">")


def _tag_of(line):
    m = re.match(r"\s*<([A-Za-z_][\w.-]*)", line)
    return m.group(1) if m else None


def apply_map_edits(text, edits):
    """zones.xml text with the map's edits applied (see above); text without edits comes back as it is."""
    if not edits:
        return text
    items, lines, i = [], text.split("\n"), 0
    while i < len(lines):
        line = lines[i]
        if line.startswith("\t<zone ") and not line.rstrip().endswith("/>"):
            end = lines.index("\t</zone>", i)
            items.append({"attrs": _pairs(line), "kids": [[_tag_of(l), _pairs(l), l] for l in lines[i + 1:end]]})
            i = end + 1
        else:
            items.append(line)
            i += 1
    zone = lambda name: next((it for it in items if isinstance(it, dict) and dict(it["attrs"]).get("name") == name), None)

    def set_attr(z, key, value):
        at = next((p for p in z["attrs"] if p[0] == key), None)
        if value is None:
            z["attrs"] = [p for p in z["attrs"] if p[0] != key]
        elif at:
            at[1] = value
        else:
            z["attrs"].append([key, value])

    def set_kids(z, tag, rows):
        old = [k for k in z["kids"] if k[0] == tag]
        indent = re.match(r"\s*", old[0][2]).group(0) if old else "\t\t"
        new = [[tag, [list(p) for p in row], _tag_line(indent, tag, row, True)] for row in rows]
        if old:
            at = z["kids"].index(old[0])
        else:
            rank = ZONE_KIDS.index(tag) if tag in ZONE_KIDS else len(ZONE_KIDS)
            before = [n for n, k in enumerate(z["kids"]) if k[0] in ZONE_KIDS and ZONE_KIDS.index(k[0]) <= rank]
            at = before[-1] + 1 if before else 0
        z["kids"] = [k for k in z["kids"][:at] if k[0] != tag] + new + [k for k in z["kids"][at:] if k[0] != tag]

    def remove(item):
        n = items.index(item)
        if n + 1 < len(items) and items[n + 1] == "":
            del items[n:n + 2]
        elif n > 0 and items[n - 1] == "":
            del items[n - 1:n + 1]
        else:
            del items[n]

    renames = dict(edits.get("renames", []))
    for it in items:
        if isinstance(it, dict) and dict(it["attrs"]).get("name") in renames:
            set_attr(it, "name", renames[dict(it["attrs"])["name"]])
    for name in edits.get("deleted", []):
        if zone(name):
            remove(zone(name))
    for name, change in edits.get("zones", {}).items():
        z = zone(name)
        if z is None:
            continue
        for key, value in change.get("attrs", {}).items():
            set_attr(z, key, value)
        for tag, rows in change.get("kids", {}).items():
            set_kids(z, tag, rows)
    pending = list(edits.get("added", {}).items())
    for _round in range(len(pending) + 1):  # an added zone may follow another added one: place those whose neighbour is there
        left = []
        for name, spec in pending:
            z = zone(name)
            after = zone(spec.get("after")) if spec.get("after") else None
            if z is None and spec.get("after") and after is None and _round < len(pending):
                left.append((name, spec))
                continue
            fresh = {"attrs": [list(p) for p in spec["attrs"]], "kids": []}
            for tag in ZONE_KIDS:
                for row in spec.get("kids", {}).get(tag, []):
                    fresh["kids"].append([tag, [list(p) for p in row], _tag_line("\t\t", tag, row, True)])
            if z is not None:
                items[items.index(z)] = fresh
                continue
            ref = after or ([it for it in items if isinstance(it, dict)] or [None])[-1]
            at = items.index(ref) + 1 if ref else next(n for n, it in enumerate(items) if it == "</zones>")
            items[at:at] = ["", fresh] if ref else [fresh]
        pending = left
        if not pending:
            break
    out = []
    for it in items:
        if isinstance(it, str):
            out.append(it)
            continue
        out.append(_tag_line("\t", "zone", it["attrs"], False))
        out.extend(k[2] for k in it["kids"])
        out.append("\t</zone>")
    return "\n".join(out)


def apply_place_edits(text, edits):
    """quest_places.xml text with the map's hunt and giver edits applied; text without edits comes back as it is."""
    hunts, givers = (edits or {}).get("hunts", {}), (edits or {}).get("givers", {})
    renames, deleted = dict((edits or {}).get("renames", [])), set((edits or {}).get("deleted", []))
    if not hunts and not givers and not renames and not deleted:
        return text
    lines = text.split("\n")
    kind = lambda l: _tag_of(l) if l.startswith("\t<") else None
    done = set()
    out = []
    for line in lines:
        if kind(line) == "giver":
            quest = dict(_pairs(line)).get("quest")
            if quest in givers:
                done.add(quest)
                if givers[quest] is not None:
                    out.append(_tag_line("\t", "giver", givers[quest]["attrs"], True))
                continue
        if kind(line) == "hunt" and dict(_pairs(line)).get("zone") in renames:  # a hunt file built before the zone was renamed or deleted on the map
            line = re.sub(r'zone="[^"]*"', lambda m: 'zone="%s"' % _encode(renames[dict(_pairs(line))["zone"]]), line, count=1)
        if kind(line) == "hunt" and dict(_pairs(line)).get("zone") in deleted:
            continue
        if kind(line) == "hunt" and dict(_pairs(line)).get("zone") in hunts:
            zone = dict(_pairs(line))["zone"]
            if zone not in done:
                out.extend(_tag_line("\t", "hunt", [["zone", zone], ["npc", n], ["count", c]], True) for n, c in hunts[zone])
                done.add(zone)
            continue
        out.append(line)
    extra_givers = [_tag_line("\t", "giver", spec["attrs"], True) for q, spec in givers.items() if q not in done and spec is not None]
    last_giver = max([n for n, l in enumerate(out) if kind(l) == "giver"], default=None)
    at = last_giver + 1 if last_giver is not None else out.index("</places>")
    out[at:at] = extra_givers
    extra_hunts = [_tag_line("\t", "hunt", [["zone", z], ["npc", n], ["count", c]], True) for z, rows in hunts.items() if z not in done for n, c in rows]
    end = out.index("</places>")
    out[end:end] = extra_hunts
    return "\n".join(out)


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
    quest_spawns = [(x, y, z, n) for n, x, y, z, _c in open_spawns if n in quest_levels()]
    smiths = smith_ids()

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
        entry = towns.setdefault(town, {"arrival": arrival, "gatekeepers": [], "grocers": [], "masters": {}, "trainers": [], "shops": [], "guides": [], "smiths": []})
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
    for npc_id in sorted(smiths):
        if npc_id not in positions:
            continue
        pos = positions[npc_id]
        town, arrival = nearest_region(pos)
        if town in towns and (dist(arrival, pos) <= 6000 or any(dist(g, pos) <= 3000 for _id, g in towns[town]["gatekeepers"] + towns[town]["grocers"])):
            towns[town]["smiths"].append((npc_id, pos))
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
        text = apply_map_edits(text, load_map_edits())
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
        for npc_id, (x, y, z) in entry["smiths"][:1]:
            lines.append('\t\t<smith npcId="%d" x="%d" y="%d" z="%d" />' % (npc_id, x, y, z))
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
    for name, min_x, max_x, min_y, max_y, min_z, max_z in UNDERGROUNDS:
        lines.append('\t<underground name="%s" minX="%d" maxX="%d" minY="%d" maxY="%d" minZ="%d" maxZ="%d" />' % (name.replace("'", "&apos;"), min_x, max_x, min_y, max_y, min_z, max_z))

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
        counts = zone_monsters((cx, cy), spawns, npcs, lo, hi, STARTER_RADIUS)
        # FPC-485: the spawn-weighted monster level, so bots leave the newbie grounds once outgrown (Zone.lastLevel), like any zone.
        mob_level = sum(npcs[npc_id][0] * count for npc_id, count in counts.items()) / max(1, sum(counts.values()))
        lines.append('\t<zone name="%s" minLevel="%d" maxLevel="%d" mobLevel="%.1f" starterRace="%s" ground="%s">' % (name, lo, hi, mob_level, race, name))  # shortcut: newbie grounds are not split into parts, a new bot starts on its race's one ground; split them when the owner reviews them
        for x, y, z in spots:
            lines.append('\t\t<spot x="%d" y="%d" z="%d" />' % (x, y, on_ground(x, y, z)))
        lines.extend(monster_lines(counts))
        lines.append("\t</zone>")

    review = []  # one record per ground, for tools/zone_review/parts.json

    def emit_zone(name, lo, hi, found, center, zone_spawns, radius=SPOT_RADIUS):
        """The <zone> elements of one ground: one per part (see "Sub-zones" above), or one under the ground's own name. Returns the parts' count."""
        points = candidates(center, zone_spawns, npcs, lo, hi, radius)
        if not points:
            problems.append("zone %s: no monster spawns in its level range" % name)
            return None
        best = min(found, key=lambda f: f[1][3])[1]
        landing = (best[0], best[1], best[2])
        auto = split_points(points)
        parts, renames, describes = apply_overrides(name, auto, problems, landing)
        if not parts:
            problems.append("zone %s: every part was dropped by OVERRIDES" % name)
            return None
        origin = centroid(points)
        labels = name_parts([w["points"] for w in parts], npcs, origin)
        names = [name] if len(parts) == 1 else ["%s: Area %d" % (name, i + 1) for i in range(len(parts))]

        def hit_of(ref):
            hit = [i for i, w in enumerate(parts) if ref in w["tags"] or names[i] == ref or names[i] == "%s: %s" % (name, ref)]
            if len(hit) != 1:
                problems.append("override on %s: %s matches %d parts" % (name, ref, len(hit)))
            return hit[0] if len(hit) == 1 else None

        descriptions = {}
        if len(parts) > 1:
            for ref, new_name in renames:
                i = hit_of(ref)
                if i is not None:
                    names[i] = "%s: %s" % (name, new_name)
        for ref, text in describes:
            i = hit_of(ref)
            if i is not None:
                descriptions[i] = text
        record = {"name": name, "minLevel": lo, "maxLevel": hi, "center": [int(center[0]), int(center[1])], "origin": [int(origin[0]), int(origin[1])],
                  "landing": list(landing), "teleports": [{"town": town, "x": x, "y": y, "z": z, "fee": fee} for town, (x, y, z, fee) in sorted(found, key=lambda f: f[1][3])], "parts": []}
        for i, (part_name, work) in enumerate(zip(names, parts)):
            part = work["points"]
            spots = pick_from(part, center)
            counts = monster_counts(part)
            mob_level = sum(npcs[npc_id][0] * count for npc_id, count in counts.items()) / max(1, sum(counts.values()))
            band_lo, band_hi = (lo, hi) if len(parts) == 1 else level_band(part, lo, hi)
            quest_min, quest_last = serve_quests(band_lo, band_hi, mob_level, counts | held_quest_monsters(part, quest_spawns, counts), quest_levels())
            lines.append('\t<zone name="%s" minLevel="%d" maxLevel="%d" mobLevel="%.1f" ground="%s"%s%s>' % (part_name.replace("'", "&apos;"), band_lo, band_hi, mob_level, name.replace("'", "&apos;"),
                         (' description="%s"' % descriptions[i].replace("&", "&amp;").replace('"', "&quot;").replace("<", "&lt;")) if i in descriptions else "",
                         ((' questMin="%d"' % quest_min) if quest_min else "") + ((' questLast="%d"' % quest_last) if quest_last else "") + ((' walkFrom="%s"' % WALK_FROM[name]) if name in WALK_FROM else "")))
            for town, (x, y, z, fee) in sorted(found, key=lambda f: f[1][3]):
                lines.append('\t\t<teleport town="%s" x="%d" y="%d" z="%d" fee="%d" />' % (town, x, y, z, fee))
            for x, y, z in spots:
                lines.append('\t\t<spot x="%d" y="%d" z="%d" />' % (x, y, on_ground(x, y, z)))
            lines.extend(monster_lines(counts))
            lines.append("\t</zone>")
            record["parts"].append({
                "name": part_name, "area": i + 1, "label": labels[i], "description": descriptions.get(i, ""), "tags": sorted(work["tags"]),
                "minLevel": band_lo, "maxLevel": band_hi, "mobLevel": round(mob_level, 1),
                "spawns": spawn_count(part), "points": [list(p) for p in part], "spots": [list(s_) for s_ in spots],
                "monsters": [[npc_id, npcs[npc_id][2], counts[npc_id], npcs[npc_id][0]] for npc_id in sorted(counts, key=lambda k: (-counts[k], k))],
                "capacity": capacity_of(spawn_count(part)), "walkToFirstSpot": int(dist(landing, spots[0])), "walkMean": int(sum(dist(landing, s_) for s_ in spots) / len(spots)),
                "levelMin": min(p[5] for p in part), "levelMax": max(p[5] for p in part)})
        pairs = []
        for i in range(len(parts)):
            for j in range(i + 1, len(parts)):
                signals, alike, step, gap_ = boundary(parts[i]["points"], parts[j]["points"])
                pairs.append({"a": names[i], "b": names[j], "signals": signals, "overlap": alike, "levelStep": step, "gap": gap_})
        record["pairs"] = pairs
        review.append(record)
        return len(parts)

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
            center = densest(center, RECENTER[name], zone_spawns, npcs, lo, hi)
        emit_zone(name, lo, hi, found, center, zone_spawns)

    destinations = load_destinations()
    areas = list(AREAS) + [o["area"] for o in OVERRIDES if o["action"] == "keep_separate" and not o.get("proposed")]
    area_recenter = {o["area"][0]: o["recenter"] for o in OVERRIDES if o["action"] == "keep_separate" and not o.get("proposed") and o.get("recenter")}
    placed = []  # (name, center, min level, max level, min z, max z, entry)
    for name, centre_dest, lo, hi, z_min, z_max, entry in areas:
        if centre_dest not in destinations:
            problems.append("area %s: no destination called %s" % (name, centre_dest))
            continue
        placed.append((name, destinations[centre_dest][:2], lo, hi, z_min, z_max, entry))
    # Quest monsters no ground holds: a small ground of their own, centered on the spawn point with the most of them within SPOT_RADIUS.
    for name, npc_ids in QUEST_AREAS:
        mine = [(x, y, z, n) for n, x, y, z, _c in open_spawns if n in npc_ids]
        if not mine:
            problems.append("quest area %s: its monsters have no spawn" % name)
            continue
        levels = [npcs[n][0] for n in npc_ids]
        lo, hi = min(levels), max(levels)
        while hi - lo + 1 < MIN_BAND:  # the band the monsters have, MIN_BAND wide at least
            lo, hi = (lo - 1, hi) if (hi - lo) % 2 else (lo, hi + 1)
        center = max(((m[0], m[1]) for m in mine), key=lambda c: sum(1 for m in mine if dist((m[0], m[1]), c) <= SPOT_RADIUS))
        placed.append((name, center, lo, hi, None, None, None))
    for name, (cx, cy), lo, hi, z_min, z_max, entry in placed:
        if entry is None:
            reachable = [d for d in {d for r in gatekeepers.values() for d in r} if routes_to(d) and d in destinations and land_of(destinations[d]) == land_of((cx, cy))]
            if not reachable:
                problems.append("area %s: no gatekeeper destination on its land to enter from" % name)
                continue
            entry = min(reachable, key=lambda d: dist(destinations[d], (cx, cy)))
        found = routes_to(entry)
        if not found:
            problems.append("area %s: no gatekeeper route to %s" % (name, entry))
            continue
        area_spawns = [sp for sp in open_spawns if (z_min is None or sp[3] >= z_min) and (z_max is None or sp[3] <= z_max)]
        center = densest((cx, cy), area_recenter[name], area_spawns, npcs, lo, hi) if name in area_recenter else (cx, cy)
        done = emit_zone(name, lo, hi, found, center, area_spawns)
        if done:
            print("  area %-44s enter %-28s walk %6d  parts %d" % (name, entry, dist(found[0][1][:2], (cx, cy)), done))

    def review_entry(label, kind, dest, z_min, z_max, lo, hi, target, note, review_by_name):
        """One MERGE_REVIEW line measured: its monsters around the destination, and how much of that the target ground already holds."""
        if dest not in destinations:
            return {"label": label, "kind": kind, "error": "no destination called %s" % dest}
        dx, dy, dz = destinations[dest]
        pool = [sp for sp in open_spawns if (z_min is None or sp[3] >= z_min) and (z_max is None or sp[3] <= z_max)]
        auto = lo is None

        def window(center):
            best = (0, 1)
            for first in range(1, 77):
                count = spawn_count(candidates(center, pool, npcs, first, first + 4, SPOT_RADIUS))
                if count > best[0]:
                    best = (count, first)
            return best[1], best[1] + 4
        if auto:
            lo, hi = window((dx, dy))
        points = candidates((dx, dy), pool, npcs, lo, hi, SPOT_RADIUS)
        near = [(p[0], p[1]) for p in candidates((dx, dy), pool, npcs, lo, hi, 12000)]
        center2 = max(near, key=lambda c: spawn_count([q for q in candidates(c, pool, npcs, lo, hi, SPOT_RADIUS)])) if near else (dx, dy)
        points2 = candidates(center2, pool, npcs, lo, hi, SPOT_RADIUS)
        ground = review_by_name.get(target) if target else None
        held = {(p[3], p[0], p[1], p[2]) for part in (ground["parts"] if ground else []) for p in part["points"]}
        held_xy = [(p[0], p[1], p[2]) for part in (ground["parts"] if ground else []) for p in part["points"]]
        everywhere = {(p[3], p[0], p[1], p[2]) for g in review_by_name.values() for part in g["parts"] for p in part["points"]}
        covered = [p for p in points if (p[3], p[0], p[1], p[2]) in everywhere]
        shared = [p for p in points if (p[3], p[0], p[1], p[2]) in held]
        same_floor = [p for p in points if any(dist(p, h) <= 1500 and abs(p[2] - h[2]) <= 800 for h in held_xy)]
        other_floor = [p for p in points if any(dist(p, h) <= 1500 and abs(p[2] - h[2]) > 800 for h in held_xy) and p not in same_floor]
        unique = spawn_count(points) - spawn_count(shared)
        z_of = sorted(p[2] for p in points)
        out = {"label": label, "kind": kind, "dest": dest, "destPoint": [dx, dy, dz], "zMin": z_min, "zMax": z_max, "minLevel": lo, "maxLevel": hi, "autoBand": auto,
               "target": target, "note": note, "spawns": spawn_count(points), "spawnPoints": len(points), "shared": spawn_count(shared), "unique": unique,
               "coveredAnywhere": spawn_count(covered), "uniqueAnywhere": spawn_count(points) - spawn_count(covered),
               "sameFloorNear": spawn_count(same_floor), "otherFloorNear": spawn_count(other_floor),
               "zRange": [z_of[0], z_of[-1]] if z_of else None, "points": [list(p) for p in points],
               "recentered": {"center": [int(center2[0]), int(center2[1])], "spawns": spawn_count(points2), "points": [list(p) for p in points2]},
               "targetPoints": [list(p) for part in (ground["parts"] if ground else []) for p in part["points"]],
               "targetLanding": ground["teleports"][0] if ground else None, "targetBand": [ground["minLevel"], ground["maxLevel"]] if ground else None,
               "targetZRange": [min(h[2] for h in held_xy), max(h[2] for h in held_xy)] if held_xy else None,
               "monsters": sorted(([npc_id, npcs[npc_id][2], count, npcs[npc_id][0]] for npc_id, count in monster_counts(points).items()), key=lambda m: -m[2])}
        real = max(out["spawns"], out["recentered"]["spawns"])
        out["realSpawns"] = real
        applied = any(o["action"] == "keep_separate" and not o.get("proposed") and o["area"][1] == dest for o in OVERRIDES)
        out["applied"] = applied
        if kind == "skipped":
            covered2 = spawn_count([p for p in points2 if (p[3], p[0], p[1], p[2]) in everywhere])
            out["recentered"]["coveredAnywhere"] = covered2
            fresh = out["recentered"]["spawns"] - covered2
            out["verdict"] = "%s: %d spawns at the destination, %d when re-centered (%d of those in no other ground), levels %d-%d.%s" % (
                "Thin" if fresh < MIN_PART else "Not thin", out["spawns"], out["recentered"]["spawns"], fresh, lo, hi, " Kept as its own zone (thin places stay in the catalog)." if applied else " NOT in the catalog: add a keep_separate override.")
            out["proposeSeparate"] = not applied
        else:
            share = (out["uniqueAnywhere"] / float(out["spawns"])) if out["spawns"] else 0.0
            out["uniqueShare"] = round(share, 2)
            head = "%d of %d spawns are in %s (%d in some ground, %d in none)" % (out["shared"], out["spawns"], target, out["coveredAnywhere"], out["uniqueAnywhere"])
            out["proposeSeparate"] = out["uniqueAnywhere"] >= 1 and not applied
            out["verdict"] = head + (". Kept as its own zone." if applied else (". Stays merged." if not out["proposeSeparate"] else ". Not in the catalog: add a keep_separate override."))
        return out

    by_name = {g["name"]: g for g in review}
    checks = [review_entry(entry[0], entry[1], entry[2], entry[3], entry[4], entry[5], entry[6], entry[7], entry[8], by_name) for entry in MERGE_REVIEW]
    for check in checks:
        print("  review %-38s %s" % (check["label"], check.get("verdict", check.get("error"))))
    lines.extend(signs)
    problems.extend(signs_problems)
    lines.append("</zones>")

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    # The dungeons' own zones hold their floors: an area of a surface ground that picked up a dungeon's spawns loses them (or goes).
    text = strip_dungeon_spots("\n".join(lines) + "\n", [(n, box) for n, box in signs_islands], npcs) if signs else ("\n".join(lines) + "\n")
    text = apply_map_edits(text, load_map_edits())  # the Population map's edits, the last layer (after OVERRIDES)
    lines = text.rstrip("\n").split("\n")
    with open(OUT, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)
    os.makedirs(os.path.dirname(REVIEW_JSON), exist_ok=True)
    with open(REVIEW_JSON, "w", encoding="utf-8", newline="\n") as handle:
        json.dump({"grounds": review, "checks": checks, "overrides": [{k: v for k, v in o.items()} for o in OVERRIDES],
                   "rule": {"longWalk": LONG_WALK, "cell": CELL, "halo": HALO, "zBand": Z_BAND, "zLink": Z_LINK, "mergeGap": MERGE_GAP, "mixSame": MIX_SAME, "levelStep": LEVEL_STEP, "maxSpan": MAX_SPAN, "minPart": MIN_PART, "minBand": MIN_BAND}}, handle, indent=0)
    print("Wrote %s: %d towns, %d zones in %d grounds." % (os.path.relpath(OUT, ROOT), len(towns), sum(1 for l in lines if l.startswith("\t<zone ")), len(review)))
    for problem in problems:
        print("  skipped: " + problem)
    for ground in review:
        for part in ground["parts"]:
            if part["walkToFirstSpot"] > LONG_WALK:
                print("  WARNING long walk-in: %s is %d from its landing (over %d); straight line, no route data" % (part["name"], part["walkToFirstSpot"], LONG_WALK))
    return 0


if __name__ == "__main__":
    sys.exit(main())
