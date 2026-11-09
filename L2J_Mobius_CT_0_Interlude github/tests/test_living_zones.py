"""The Living Population zone catalog (zones.xml, written by tools/build_living_zones.py) matches its generator's rules."""

from pathlib import Path
import sys
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import build_living_zones as tool  # noqa: E402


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


if __name__ == "__main__":
    unittest.main()
