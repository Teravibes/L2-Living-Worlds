"""Each check_config check fires on one bad case and stays quiet on the matching good case (fake game folder in a tempdir)."""
import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent / "tools" / "data_validators"
sys.path.insert(0, str(HERE))
from index import Index  # noqa: E402

_spec = importlib.util.spec_from_file_location("check_config", HERE / "check_config.py")
cc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cc)

JAVA = """package org.l2jmobius.gameserver.config;
public class FooConfig
{
	public static void load(String baseConfigPath)
	{
		String fooConfigFile = String.format("./%%s/Foo.ini", baseConfigPath);
		final ConfigReader config = new ConfigReader(fooConfigFile);
		%s
	}
}
"""


def scan(java_body, ini, extra=None):
    with tempfile.TemporaryDirectory() as tmp:
        game = Path(tmp)
        files = {"java/org/l2jmobius/gameserver/config/FooConfig.java": JAVA % java_body, "dist/game/config/Foo.ini": ini}
        files.update(extra or {})
        for rel, text in files.items():
            f = game / rel
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_text(text)
        return [(f["check"], f["key"]) for f in cc.scan(Index(game))]


class ConfigChecks(unittest.TestCase):
    def test_key_missing(self):
        self.assertIn(("INI_KEY_MISSING", "config/Foo.ini:Rate"), scan('R = config.getInt("Rate", 5);', "Other = 1\n"))
        self.assertEqual([], scan('R = config.getInt("Rate", 5);', "Rate = 1\n"))

    def test_contains_key_guard_is_quiet(self):
        self.assertEqual([], scan('if (config.containsKey("Rate")) { R = config.getInt("Rate", 5); }', "# no keys\n"))

    def test_key_unread_and_near_miss(self):
        got = scan('R = config.getInt("Rate", 5);', "rate = 1\n")
        self.assertIn(("INI_KEY_UNREAD", "config/Foo.ini:rate"), got)
        self.assertIn(("INI_KEY_MISSING", "config/Foo.ini:Rate"), got)
        self.assertEqual([], scan('R = config.getInt("Rate", 5);', "Rate = 1\n"))

    def test_dynamic_key_reads_its_family(self):
        body = 'for (String n : NAMES) { R = config.getInt(n + "Max", 1); }'
        self.assertEqual([], scan(body, "AMax = 1\n"))

    def test_key_in_local_variable_keeps_its_literal_part(self):
        body = 'for (String n : NAMES) { final String k = n + "Max" + 1; R = config.getInt(k, 1); }'
        self.assertEqual([("INI_KEY_UNREAD", "config/Foo.ini:Dead")], scan(body, "AMax1 = 1\nDead = 2\n"))

    def test_wrong_file(self):
        extra = {"dist/game/config/Bar.ini": "Else = 1\nRate = 1\n", "java/org/l2jmobius/gameserver/config/BarConfig.java": JAVA.replace("Foo", "Bar") % 'E = config.getInt("Else", 1);'}
        got = scan('R = config.getInt("Rate", 5);', "Other = 1\n", extra)
        self.assertIn(("INI_KEY_WRONG_FILE", "config/Foo.ini:Rate"), got)

    def test_default_conflict(self):
        self.assertIn(("INI_DEFAULT_CONFLICT", "config/Foo.ini:Rate"), scan('A = config.getInt("Rate", 5); B = config.getInt("Rate", 6);', "Rate = 1\n"))
        self.assertEqual([], scan('A = config.getInt("Rate", 5); B = config.getInt("Rate", 5);', "Rate = 1\n"))

    def test_bad_value(self):
        self.assertIn(("INI_BAD_VALUE", "config/Foo.ini:Rate"), scan('R = config.getInt("Rate", 5);', "Rate = 1.5\n"))
        self.assertIn(("INI_BAD_VALUE", "config/Foo.ini:On"), scan('R = config.getBoolean("On", false);', "On = True \n"))
        self.assertEqual([], scan('R = config.getBoolean("On", false);\nX = config.getInt("Rate", 5);', "On = True\nRate = -3\n"))

    def test_file_missing_and_unread(self):
        extra = {"java/org/l2jmobius/gameserver/config/BarConfig.java": JAVA.replace("Foo.ini", "Gone.ini").replace("FooConfig", "BarConfig") % 'R = config.getInt("A", 5);'}
        self.assertIn(("INI_FILE_MISSING", "config/Gone.ini"), scan("", "A = 1\n", extra))
        self.assertIn(("INI_FILE_UNREAD", "config/Lonely.ini"), scan('R = config.getInt("A", 5);', "A = 1\n", {"dist/game/config/Lonely.ini": "B = 1\n"}))
        self.assertEqual([], scan('R = config.getInt("A", 5);', "A = 1\n"))

    def test_module_ini(self):
        mod = "public class M { void f(Object context) { context.config().getInt(\"Size\", 3); } }"
        extra = {"dist/game/modules/m/config/module.ini": "Size = 2\nEnabled = True\n", "dist/game/modules/m/scripts/M.java": mod}
        self.assertEqual([], scan('R = config.getInt("A", 5);', "A = 1\n", extra))
        extra["dist/game/modules/m/config/module.ini"] = "Sise = 2\nEnabled = True\n"
        got = scan('R = config.getInt("A", 5);', "A = 1\n", extra)
        self.assertIn(("INI_KEY_MISSING", "modules/m/config/module.ini:Size"), got)


if __name__ == "__main__":
    unittest.main()
