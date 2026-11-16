"""Check-report guards must reject empty or misleading native test runs."""
import importlib.util
from pathlib import Path
import unittest


spec = importlib.util.spec_from_file_location("living_population_runner", Path(__file__).with_name("run_living_population.py"))
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)


class CheckReportTests(unittest.TestCase):
    def test_positive_native_and_behavior_counts(self):
        self.assertEqual(runner.check_reports("Storage: 28 behavior checks passed\nNative: 54 checks passed"),
                         ["Storage: 28 behavior checks passed", "Native: 54 checks passed"])

    def test_zero_checks_fail(self):
        for report in ("Native: 0 checks passed", "Storage: 0 behavior checks passed"):
            with self.subTest(report=report), self.assertRaises(RuntimeError):
                runner.check_reports(report)

    def test_missing_or_malformed_report_fails(self):
        for report in ("", "OK", "some checks passed"):
            with self.subTest(report=report), self.assertRaises(RuntimeError):
                runner.check_reports(report)

    def test_positive_report_does_not_hide_zero_report(self):
        with self.assertRaises(RuntimeError):
            runner.check_reports("Native: 1 checks passed\nOther: 0 checks passed")


if __name__ == "__main__":
    unittest.main()
