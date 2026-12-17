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

    def test_report(self):
        text = summary.report(self.modes)
        self.assertIn("== CLASSIC", text)
        self.assertIn("kills per death 2", text)
        self.assertIn("no deaths", text)


if __name__ == "__main__":
    unittest.main()
