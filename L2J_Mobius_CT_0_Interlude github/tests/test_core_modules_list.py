"""Checks that dist/game/modules/core-modules.txt names exactly the module folders the server ships.

The launcher's Modules panel uses that list to split installed modules into "Core modules" (shipped with
the server files) and "User modules" (added by the player). A shipped module missing from the list would
show up as a user module, and a stale entry would mark a player's own module as core.
"""

import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
MODULES = os.path.join(HERE, "..", "dist", "game", "modules")
LIST = os.path.join(MODULES, "core-modules.txt")


def listed_ids():
    ids = []
    with open(LIST, encoding="utf-8") as f:
        for raw in f:
            line = raw.strip()
            if line and not line.startswith("#"):
                ids.append(line)
    return ids


def shipped_ids():
    return sorted(
        name
        for name in os.listdir(MODULES)
        if os.path.isfile(os.path.join(MODULES, name, "module.json"))
    )


class CoreModulesListTest(unittest.TestCase):
    def test_no_duplicates(self):
        listed = listed_ids()
        self.assertEqual(sorted(set(listed)), sorted(listed), "an id is listed more than once")

    def test_every_shipped_module_is_listed(self):
        missing = sorted(set(shipped_ids()) - set(listed_ids()))
        self.assertEqual([], missing, "shipped modules missing from core-modules.txt")

    def test_every_listed_module_is_shipped(self):
        stale = sorted(set(listed_ids()) - set(shipped_ids()))
        self.assertEqual([], stale, "core-modules.txt names modules that are not shipped")


if __name__ == "__main__":
    unittest.main()
