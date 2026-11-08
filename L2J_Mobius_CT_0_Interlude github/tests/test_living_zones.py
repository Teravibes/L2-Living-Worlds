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
        dungeon = tool.seven_signs_only()
        listed = [(name, lo, hi) for name, lo, hi in tool.ZONES] + [(a[0], a[2], a[3]) for a in tool.AREAS]
        self.assertEqual(len({n for n, _lo, _hi in listed}), len(listed), "a zone name is listed twice")
        for name, lo, hi in listed:
            zone = zones.get(name.replace("'", "&apos;")) or zones.get(name)
            self.assertIsNotNone(zone, name + " is in ZONES but missing from zones.xml (re-run tools/build_living_zones.py)")
            self.assertEqual((int(zone.get("minLevel")), int(zone.get("maxLevel"))), (lo, hi), name)
            if name not in tool.SEVEN_SIGNS_KEPT:
                listed = {int(m.get("npcId")) for m in zone.iter("monster")}
                self.assertFalse(listed & dungeon, name + " lists Seven Signs dungeon monsters")


if __name__ == "__main__":
    unittest.main()
