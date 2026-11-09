"""Static quest reach: which quest steps a bot can hunt at which level, from zones.xml and quest_places.xml (no runs).

Mirrors ColdLife.questHuntable: a bot of level L may use a non-starter zone when minLevel - 3 <= L <= lastLevel, and a step is
huntable there when the zone lists one of the step's monsters or quest_places.xml adds it to that zone.
"""

import xml.etree.ElementTree as ET

OUTGROWN_GAP = 5  # ZoneCatalog.Zone.OUTGROWN_GAP
OUTLEVEL_SLACK = 4  # ZoneChooser.OUTLEVEL_SLACK


def last_level(zone):
    mob = float(zone.get("mobLevel") or 0)
    return int(mob + OUTGROWN_GAP) if mob > 0 else int(zone.get("maxLevel")) + OUTLEVEL_SLACK


def zones_of(zones_xml):
    """name -> (ground, minLevel, lastLevel, starterRace or None, listed monster ids)."""
    out = {}
    for z in ET.fromstring(zones_xml).iter("zone"):
        out[z.get("name")] = (z.get("ground") or z.get("name"), int(z.get("minLevel")), last_level(z), z.get("starterRace"), {int(m.get("npcId")) for m in z.iter("monster")})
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


def reach(zones, hunts, step_key, monsters):
    """The zone names where a non-starter zone fits some level of the quest and holds one of the step's monsters."""
    _id, _name, low, high, _n = step_key
    found = set()
    for name, (_ground, first, last, race, listed) in zones.items():
        slack = 0 if race else 3  # a newbie ground takes the young; any other zone takes a bot three levels under it
        if first - slack <= high and last >= low and (monsters & (listed | hunts.get(name, set()))):
            found.add(name)
    return found
