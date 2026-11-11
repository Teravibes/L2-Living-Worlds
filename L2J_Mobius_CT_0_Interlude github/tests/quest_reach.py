"""Static quest reach: which quest steps a bot can hunt at which level, from zones.xml and quest_places.xml (no runs).

Mirrors ColdLife.questHuntable: a bot of level L may use a non-starter zone when minLevel - 3 <= L <= lastLevel, a newbie ground
when L <= maxLevel, and a step is huntable there when the zone lists one of the step's monsters or quest_places.xml adds it to that zone.
last_level mirrors ZoneCatalog.Zone.lastLevel (OUTGROWN_GAP, OUTLEVEL_SLACK); change both together. A step must be huntable at EVERY
level of its quest's range (not just overlap it), by a zone whose spots all lie on one land (ZoneCatalog.sameLand: the island boxes).
"""

import xml.etree.ElementTree as ET

OUTGROWN_GAP = 5  # ZoneCatalog.Zone.OUTGROWN_GAP
OUTLEVEL_SLACK = 4  # ZoneChooser.OUTLEVEL_SLACK


def last_level(zone):
    mob = float(zone.get("mobLevel") or 0)
    if zone.get("starterRace"):
        return int(zone.get("maxLevel"))
    last = int(mob + OUTGROWN_GAP) if mob > 0 else int(zone.get("maxLevel")) + OUTLEVEL_SLACK
    return max(last, int(zone.get("questLast") or 0))  # ZoneCatalog.Zone.questLastLevel


def islands_of(zones_xml):
    big = 1 << 31
    return [tuple(int(i.get(k)) for k in ("minX", "maxX", "minY", "maxY")) + (int(i.get("minZ") or -big), int(i.get("maxZ") or big)) for i in ET.fromstring(zones_xml).iter("island")]


def island_at(islands, x, y, z=0):
    """The first island box holding the point, else -1 (the mainland), as ZoneCatalog.islandAt (a dungeon's box is a band in z too)."""
    for n, (x0, x1, y0, y1, z0, z1) in enumerate(islands):
        if x0 <= x <= x1 and y0 <= y <= y1 and z0 <= z <= z1:
            return n
    return -1


def zones_of(zones_xml):
    """name -> (ground, minLevel, lastLevel, starterRace or None, listed monster ids, spots as (x, y), spots as (x, y, z))."""
    out = {}
    for z in ET.fromstring(zones_xml).iter("zone"):
        out[z.get("name")] = (z.get("ground") or z.get("name"), min(int(z.get("minLevel")), int(z.get("questMin") or 99)), last_level(z), z.get("starterRace"), {int(m.get("npcId")) for m in z.iter("monster")}, [(int(s.get("x")), int(s.get("y"))) for s in z.iter("spot")], [(int(s.get("x")), int(s.get("y")), int(s.get("z"))) for s in z.iter("spot")])
    return out


def hunts_of(places_xml):
    out = {}
    for h in ET.fromstring(places_xml).iter("hunt"):
        out.setdefault(h.get("zone"), set()).add(int(h.get("npc")))
    return out


def steps_of(quests_xml):
    """(quest id, name, minLevel, maxLevel, step number) -> monster ids of that step."""
    out = {}
    for q in ET.fromstring(quests_xml).iter("quest"):
        for number, step in enumerate(q.iter("step")):
            out[(int(q.get("id")), q.get("name"), int(q.get("minLevel")), int(q.get("maxLevel")), number)] = {int(f.get("npc")) for f in step.iter("from")}
    return out


def usable(zone, level):
    _ground, first, last, race = zone[:4]
    return first <= level <= last if race else first - 3 <= level <= last


def reach(zones, hunts, step_key, monsters, level=None):
    """The zone names where the step can be hunted at that level (default: any level of the quest's range)."""
    _id, _name, low, high, _n = step_key
    levels = range(low, high + 1) if level is None else [level]
    return {name for name, zone in zones.items() if (monsters & (zone[4] | hunts.get(name, set()))) and any(usable(zone, lv) for lv in levels)}


def unreachable_levels(zones, hunts, step_key, monsters):
    """The levels of the quest's range at which no zone offers the step."""
    _id, _name, low, high, _n = step_key
    return [lv for lv in range(low, high + 1) if not reach(zones, hunts, step_key, monsters, lv)]
