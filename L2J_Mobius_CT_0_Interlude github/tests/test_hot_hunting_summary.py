"""tools/hot_hunting_summary.py: parses the hot hunting log and compares the two hunts."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools"))
import hot_hunting_summary as summary  # noqa: E402

LOG = """2026-12-18 10:00:00\tCLASSIC\tAria\t20\tKILL\tHP 80%, MP 50%
2026-12-18 10:30:00\tCLASSIC\tAria\t20\tDEATH\tfighting Wolf
2026-12-18 11:00:00\tCLASSIC\tBran\t21\tKILL\tHP 40%, MP 90%
2026-12-18 11:00:00\tCLASSIC\t-\t0\tSUMMARY\tCLASSIC: kill=2
broken line
2026-12-18 12:00:00\tV2\tAria\t21\tKILL\tHP 95%, MP 60%
2026-12-18 12:30:00\tV2\tAria\t21\tREST\tHP 60%, stands at 95%
2026-12-18 13:00:00\tV2\tBran\t22\tRUN\tWolf, death chance 30.0%
2026-12-18 13:00:00\tV2\t-\t0\tTIME\thunting=7200 resting=1800 fighting=3600 idle=1800
2026-12-18 13:01:00\tV2\tBran\t22\tPICK\tWolf lvl 22, pulls 0, death chance 1.5%
2026-12-18 13:02:00\tV2\tBran\t22\tPOTION\t2 at 40% HP
2026-12-18 13:03:00\tV2\tBran\t22\tKILL\tHP 70%, MP 50%, exp 1000
2026-12-18 13:04:00\tV2\tBran\t22\tKILL\tHP 60%, MP 50%, exp 1000, took 30% (book 5%, x4.4)
2026-12-18 13:05:00\tV2\tBran\t22\tSEARCH\tnothing to fight for 20 s at its spot, zone Plains of Dion A1
2026-12-18 13:06:00\tV2\t-\t0\tTIME\thunting=60 resting=0 fighting=0 idle=60 looting=20 walking=30 standing=10
"""


class HotHuntingSummaryTest(unittest.TestCase):
    def setUp(self):
        self.modes = summary.summarize(summary.parse(LOG.splitlines(True)))

    def test_modes_apart(self):
        self.assertEqual(sorted(self.modes), ["CLASSIC", "V2"])

    def test_summary_and_broken_lines_skipped(self):
        self.assertEqual(sum(self.modes["CLASSIC"]["counts"].values()), 3)

    def test_counts_and_deaths(self):
        self.assertEqual(self.modes["CLASSIC"]["counts"]["KILL"], 2)
        self.assertEqual(self.modes["CLASSIC"]["deaths"]["Aria"], 1)
        self.assertEqual(self.modes["V2"]["counts"]["RUN"], 1)
        self.assertEqual(self.modes["CLASSIC"]["kill_hp"], [80, 40])

    def test_bot_hours(self):
        v2 = self.modes["V2"]
        self.assertEqual(v2["seconds"]["hunting"], 7260)
        self.assertEqual(v2["potions"], 2)
        self.assertEqual(v2["exp"], 2000)
        self.assertEqual(v2["counts"]["TIME"], 0)
        text = summary.report(self.modes)
        self.assertIn("per active bot hour (2.0 bot hours): kills 1.5", text)
        self.assertIn("resting 25%", text)
        self.assertIn("expected deaths 0.01", text)

    def test_measured_costs_and_idle(self):
        v2 = self.modes["V2"]
        self.assertEqual(v2["costs"], [(30, 5, 4.4)])
        self.assertEqual(v2["search_zones"]["Plains of Dion A1"], 1)
        self.assertEqual(v2["kill_hp"], [95, 70, 60])
        text = summary.report(self.modes)
        self.assertIn("measured fights 1: HP taken avg 30%, book said avg 5%, real to book median x4.4", text)
        self.assertIn("nothing to fight split: looting 0%, walking 0%, standing 0%", text)
        self.assertIn("idle at its spot by zone: Plains of Dion A1 1", text)

    def test_report(self):
        text = summary.report(self.modes)
        self.assertIn("== CLASSIC", text)
        self.assertIn("kills per death 2", text)
        self.assertIn("no deaths", text)


if __name__ == "__main__":
    unittest.main()
