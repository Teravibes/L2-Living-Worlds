"""run.py: a crash in one module is reported as CHECK_CRASH and the other modules still run."""
import importlib.util
import sys
import tempfile
import types
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent / "tools" / "data_validators"
sys.path.insert(0, str(HERE))
_spec = importlib.util.spec_from_file_location("dv_run", HERE / "run.py")
dv_run = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(dv_run)


def fake(area, scan):
    return types.SimpleNamespace(AREA=area, CHECKS={area.upper(): "x"}, REVIEWED={}, scan=scan, __file__=f"check_{area}.py")


def boom(ix):
    raise ValueError("bad")


class Runner(unittest.TestCase):
    def test_crash_reported_and_run_continues(self):
        ok = fake("good", lambda ix: [{"check": "GOOD", "key": "k", "file": "f", "line": 1, "message": "m"}])
        dv_run.modules = lambda: iter([fake("bad", boom), ok])
        with tempfile.TemporaryDirectory() as d:
            out = dv_run.run(d)
        self.assertEqual([f["check"] for f in out], ["CHECK_CRASH", "GOOD"])
        self.assertEqual(out[0]["key"], "bad")
        self.assertIn("ValueError", out[0]["message"])


if __name__ == "__main__":
    unittest.main()
