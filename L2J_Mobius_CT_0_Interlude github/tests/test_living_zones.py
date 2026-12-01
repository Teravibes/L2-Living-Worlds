"""The Living Population zone catalog (zones.xml, written by tools/build_living_zones.py) matches its generator's rules."""

from pathlib import Path
import subprocess
import sys
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import build_living_zones as tool  # noqa: E402
sys.path.insert(0, str(ROOT / "tests"))
import quest_reach as reach  # noqa: E402


def old_file(name):
    """A data file of the module as origin/main has it (None when git cannot say)."""
    top = subprocess.run(["git", "rev-parse", "--show-prefix"], cwd=ROOT, capture_output=True, text=True).stdout.strip()
    shown = subprocess.run(["git", "show", "origin/main:" + top + "dist/game/modules/living-population/data/" + name], cwd=ROOT, capture_output=True, text=True)
    return shown.stdout if shown.returncode == 0 else None


def zone_renames():
    """old zone name -> new one, from data/zone_renames.tsv (saved bots are moved by ColdBotDao.renameZones)."""
    path = Path(tool.OUT).parent / "zone_renames.tsv"
    out = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            cols = line.rstrip("\n").split("\t")
            if not line.startswith("#") and len(cols) == 2:
                out[cols[0]] = cols[1]
    return out


def pre_split_names():
    """Zone names a bot row may still hold from before the grounds were split: the zones of zones.xml on origin/main (None when git cannot say)."""
    text = old_file("zones.xml")
    return None if text is None else sorted(z.get("name") for z in ET.fromstring(text).iter("zone"))


# (quest id, step number) -> why no zone can ever offer it. Empty: every step of every quest is huntable at every level of its range, each in a zone
# within 6000 of a spawn of its monster (QUEST_AREAS in build_living_zones makes a small ground where none is). A step with no spawn in the
# datapack or an event-only monster would be listed here with that reason, never faked.
IMPOSSIBLE_QUEST_STEPS = {}


class LivingZonesTest(unittest.TestCase):
    def test_every_listed_zone_is_in_the_catalog_and_none_hunts_seven_signs_dungeons(self):
        catalog = ET.parse(tool.OUT).getroot()
        zones = {z.get("name"): z for z in catalog.iter("zone")}
        grounds = {}
        for z in catalog.iter("zone"):
            grounds.setdefault(z.get("ground"), []).append(z)
        dungeon = tool.seven_signs_only()
        listed = [(name, lo, hi) for name, lo, hi in tool.ZONES] + [(a[0], a[2], a[3]) for a in tool.AREAS]
        self.assertEqual(len({n for n, _lo, _hi in listed}), len(listed), "a zone name is listed twice")
        for name, lo, hi in listed:
            parts = grounds.get(name)
            self.assertTrue(parts, name + " is in ZONES but missing from zones.xml (re-run tools/build_living_zones.py)")
            if len(parts) == 1:
                self.assertEqual((int(parts[0].get("minLevel")), int(parts[0].get("maxLevel"))), (lo, hi), name)
            for zone in parts:
                self.assertTrue(lo - 1 <= int(zone.get("minLevel")) <= int(zone.get("maxLevel")) <= hi + 1, zone.get("name") + " leaves its ground's band")
                if name not in tool.SEVEN_SIGNS_KEPT:
                    listed = {int(m.get("npcId")) for m in zone.iter("monster")}
                    self.assertFalse(listed & dungeon, zone.get("name") + " lists Seven Signs dungeon monsters")

    def test_every_sub_zone_is_a_zone_with_a_ground_a_teleport_and_a_unique_name(self):
        zones = list(ET.parse(tool.OUT).getroot().iter("zone"))
        names = [z.get("name") for z in zones]
        self.assertEqual(len(names), len(set(names)), "two zones share a name")
        for z in zones:
            ground = z.get("ground")
            self.assertTrue(ground, z.get("name") + " has no ground")
            self.assertTrue(z.get("name") == ground or z.get("name").startswith(ground + ": Area "), z.get("name") + " is not named after its ground")
            self.assertTrue(z.findall("spot"), z.get("name") + " has no spot")
            if z.get("starterRace") is None:
                self.assertTrue(z.findall("teleport"), z.get("name") + " has no teleport")
        by_ground = {}
        for z in zones:
            by_ground.setdefault(z.get("ground"), []).append(z.get("name"))
        for ground, parts in by_ground.items():
            if len(parts) > 1:
                self.assertEqual(sorted(parts), sorted("%s: Area %d" % (ground, i + 1) for i in range(len(parts))), ground + " is not numbered 1..n")

    def test_no_spot_is_under_or_over_its_geodata_ground(self):
        self.assertEqual(tool.on_ground(-75181, 165028, -35924), -3600)  # Windmill Hill's typo spawn row, flat ground -3600
        self.assertEqual(tool.on_ground(88112, 253777, -9278), -9278)  # a dungeon wall point: the lone layer is the surface far above
        self.assertEqual(tool.on_ground(180191, -180352, 196), 196)  # a stacked mine cell: no guessing the floor
        for z in ET.parse(tool.OUT).getroot().iter("zone"):
            if z.get("signs") is None:
                for s in z.iter("spot"):
                    x, y, h = int(s.get("x")), int(s.get("y")), int(s.get("z"))
                    self.assertEqual(tool.on_ground(x, y, h), h, "%s: spot %d,%d,%d is off its geodata ground" % (z.get("name"), x, y, h))

    def test_areas_split_by_mix_level_height_and_merge_across_a_small_gap(self):
        def spawn(x, npc, level, z=0, y=0, count=5):
            return (x, y, z, npc, count, level)
        ghouls = [spawn(x, 1, 36) for x in (0, 1500, 3000)]
        # same mix and level with a small gap: one area
        self.assertEqual(len(tool.split_points(ghouls + [spawn(5500, 1, 36)])), 1)
        # touching, but another monster mix: two areas
        self.assertEqual(len(tool.split_points(ghouls + [spawn(x, 2, 36) for x in (5500, 7000, 8500)])), 2)
        # touching, the same kinds in other proportions but a level step: two areas
        self.assertEqual(len(tool.split_points([spawn(x, 1, 36) for x in (0, 1500, 3000)] + [spawn(x, 3, 41) for x in (5500, 7000, 8500)])), 2)
        # close on the map, but 3000 higher (a cave under the field): two areas
        self.assertEqual(len(tool.split_points(ghouls + [spawn(x, 1, 36, z=3000) for x in (0, 1500, 3000)])), 2)
        # a thin area that differs in mix stays its own area (nothing is folded into a neighbour for being small)
        thin = tool.split_points(ghouls + [spawn(5500, 2, 36, count=1)])
        self.assertEqual(sorted(tool.spawn_count(part) for part in thin), [1, 15])
        # far apart: two areas
        self.assertEqual(len(tool.split_points(ghouls + [spawn(x, 1, 36) for x in (20000, 21500, 23000)])), 2)

    def test_every_accepted_override_area_and_every_skipped_place_is_in_the_catalog(self):
        names = {z.get("ground") for z in ET.parse(tool.OUT).getroot().iter("zone")}
        for entry in tool.OVERRIDES:
            if entry["action"] == "keep_separate" and not entry.get("proposed"):
                self.assertIn(entry["area"][0], names, entry["area"][0] + " is accepted in OVERRIDES but not in zones.xml")
        applied = {o["area"][1] for o in tool.OVERRIDES if o["action"] == "keep_separate" and not o.get("proposed")}
        for label, kind, dest, *_rest in tool.MERGE_REVIEW:
            if kind == "skipped":
                self.assertTrue(dest in applied or any(dest == a[1] for a in tool.AREAS), label + " was skipped as thin but thin places stay in the catalog")

    def test_areas_are_numbered_by_walk_order_and_overrides_apply(self):
        near = [(x, 0, 0, 1, 5, 36) for x in (1000, 2500)]
        far = [(x, 0, 0, 2, 5, 41) for x in (6000, 7500)]
        farther = [(x, 0, 0, 3, 5, 45) for x in (12000, 13500)]
        parts = tool.split_points(far + farther + near)
        problems = []
        saved = list(tool.OVERRIDES)
        try:
            tool.OVERRIDES[:] = [
                {"ground": "G", "action": "describe", "part": "#2", "text": "past the pillars"},
                {"ground": "G", "action": "rename", "part": "#3", "name": "Cave"},
                {"ground": "G", "action": "drop", "part": "#1", "proposed": True},
            ]
            work, renames, describes = tool.apply_overrides("G", parts, problems, (0, 0, 0))
            self.assertEqual([w["points"][0][3] for w in work], [1, 2, 3], "not in walk order")
            self.assertEqual((renames, describes), ([("#3", "Cave")], [("#2", "past the pillars")]))
            tool.OVERRIDES[:] = [{"ground": "G", "action": "merge", "parts": ["#1", "#2"]}, {"ground": "G", "action": "drop", "part": "#3"}]
            work, _renames, _describes = tool.apply_overrides("G", parts, problems, (0, 0, 0))
            self.assertEqual([sorted({p[3] for p in w["points"]}) for w in work], [[1, 2]])
            tool.OVERRIDES[:] = [{"ground": "G", "action": "split", "part": "#1", "monsters": [[1]]}, {"ground": "G", "action": "merge", "parts": ["#9", "#1"]}]
            work, _renames, _describes = tool.apply_overrides("G", parts, problems, (0, 0, 0))
            self.assertEqual(len(work), 3)
            self.assertEqual(len(problems), 2, "a part reference that matches nothing must be reported")
        finally:
            tool.OVERRIDES[:] = saved

    def test_every_quest_hunt_is_in_a_real_area_and_every_quest_step_is_huntable_at_every_level(self):
        data = ROOT / "dist" / "game" / "modules" / "living-population" / "data"
        zones = reach.zones_of((data / "zones.xml").read_text(encoding="utf-8"))
        hunts = reach.hunts_of((data / "quest_places.xml").read_text(encoding="utf-8"))
        for zone, npcs in hunts.items():
            self.assertIn(zone, zones, "quest_places.xml sends a hunt to a zone that is gone (re-run tools/build_living_quests.py)")
            self.assertFalse(npcs & zones[zone][4], zone + " lists a monster quest_places.xml adds to it")
        islands = reach.islands_of((data / "zones.xml").read_text(encoding="utf-8"))
        for name, zone in zones.items():
            self.assertEqual(len({reach.island_at(islands, x, y, z) for x, y, z in zone[6]}), 1, name + " has spots on more than one land")
        # A quest monster is hunted where it spawns: every monster a zone lists for a quest has a spawn within 6000 of a spot of that zone.
        spawns = {}
        for npc_id, x, y, _z, _count in tool.load_spawns(tool.load_npcs()):
            spawns.setdefault(npc_id, []).append((x, y))
        for zone, npcs in hunts.items():
            for npc in npcs:
                near = min(((x - sx) ** 2 + (y - sy) ** 2) ** 0.5 for x, y in spawns[npc] for sx, sy in zones[zone][5])
                self.assertLessEqual(near, 6000, "%s is sent monster %d, whose nearest spawn is %d from it" % (zone, npc, near))
        steps = reach.steps_of((data / "quests.xml").read_text(encoding="utf-8"))
        for key, monsters in steps.items():
            if key[0] == 159:
                self.assertEqual(reach.unreachable_levels(zones, hunts, key, monsters), [], "Q159 (levels 12 to 19) cannot be hunted at some level")
                self.assertFalse(any(zones[z][3] for z in zones if monsters & hunts.get(z, set())), "Q159's monster is added to a newbie ground, which ends at level 10")
        impossible = {key: why for key, why in IMPOSSIBLE_QUEST_STEPS.items()}
        for key, monsters in steps.items():
            gap = reach.unreachable_levels(zones, hunts, key, monsters)
            if (key[0], key[4]) in impossible:
                self.assertTrue(gap, "quest %d step %d is listed as impossible (%s) but can be hunted: remove it from IMPOSSIBLE_QUEST_STEPS" % (key[0], key[4], impossible[(key[0], key[4])]))
            else:
                self.assertEqual(gap, [], "quest %d %s step %d cannot be hunted at levels %s (an area holding a quest monster keeps the levels its quests serve: build_living_zones.serve_quests; build_living_quests places the rest)" % (key[0], key[1], key[4], gap))

    def test_every_pre_split_zone_name_is_a_zone_or_a_ground_for_the_bot_row_migration(self):
        names = pre_split_names()
        if names is None:
            self.skipTest("origin/main is not available to compare with")
        zones = list(ET.parse(tool.OUT).getroot().iter("zone"))
        current = {z.get("name") for z in zones}
        grounds = {z.get("ground") for z in zones}
        self.assertGreater(len(names), 60)
        renames = zone_renames()
        for old, new in renames.items():
            self.assertIn(new, current, "data/zone_renames.tsv moves saved bots from " + old + " to " + new + ", which is not a zone")
        for name in names:
            self.assertTrue(name in current or name in grounds or name in renames, name + " is neither a zone nor a ground now, nor in data/zone_renames.tsv; saved bots holding it cannot be moved (ZoneCatalog.migrated, ColdBotDao.renameZones)")


if __name__ == "__main__":
    unittest.main()
