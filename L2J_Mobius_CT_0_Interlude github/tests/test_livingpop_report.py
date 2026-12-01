"""Live-vs-model spans of tools/livingpop_report.py: a death that ends a hunting span counts toward it."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools"))
import livingpop_report as rep  # noqa: E402


def row(t, activity, zone="Z", deaths=0, exp=0, phase="cold", kills=0, adena=0):
    return {"t": t, "activity": activity, "zone": zone, "deaths": deaths, "exp_total": exp, "phase": phase, "kills": kills, "adena": adena, "level": 20}


class LiveModelSpans(unittest.TestCase):
    def test_hunting_to_dead_is_a_span_with_its_death(self):
        rows = [row(0, "hunting"), row(900000, "hunting", exp=100), row(1800000, "dead", zone="", deaths=1, exp=90)]
        spans = list(rep.live_model_spans(rows, 900000))
        self.assertEqual(2, len(spans))
        self.assertEqual(1, sum(max(0, c["deaths"] - p["deaths"]) for p, c in spans))

    def test_dead_to_hunting_and_phase_changes_do_not_count(self):
        rows = [row(0, "dead"), row(900000, "hunting"), row(1800000, "hunting", phase="hot")]
        self.assertEqual([], list(rep.live_model_spans(rows, 900000)))

    def test_gaps_longer_than_two_intervals_do_not_count(self):
        self.assertEqual([], list(rep.live_model_spans([row(0, "hunting"), row(3000000, "dead", deaths=1)], 900000)))

    def test_report_shows_hot_deaths(self):
        samples = []
        for bot, phase in ((1, "hot"), (2, "cold")):
            for k in range(8):
                dead = (k == 5)
                samples.append({**row(k * 900000, "dead" if dead else "hunting", deaths=1 if k >= 5 else 0, exp=k * 1000, phase=phase), "id": bot, "name": "B%d" % bot, "sim": "x", "class": 1, "class_name": "F",
                                "exp_into_level": 0, "gear_tier": 1, "soulshots": 0, "escapes": 0, "adena_earned": 0, "items_worth": 0, "town": "", "clan_id": 0})
        text = rep.report(sorted(samples, key=lambda r: (r["t"], r["id"])), [], 6, 80)
        section = text.split("## Live vs model")[1].split("## Clan members")[0]
        self.assertIn("| 0.67 | 0.67 |", section)  # cold and hot deaths per hour are not 0


if __name__ == "__main__":
    unittest.main()
