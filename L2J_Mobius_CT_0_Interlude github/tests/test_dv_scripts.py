"""Unit tests for tools/data_validators/check_scripts.py: one bad case that fires and one good case that stays quiet per check.

Run from the game folder: python3 -I -m unittest discover -s tests -p test_dv_scripts.py
(`python3 -I -m unittest tests/test_dv_scripts.py` cannot import `tests` under -I: -I drops the current folder from sys.path.)
"""

import shutil
import sys
import tempfile
import unittest
from pathlib import Path

GAME = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(GAME / "tools" / "data_validators"))
from index import Index  # noqa: E402
import check_scripts  # noqa: E402

BASE = {
    "stats/npcs/n.xml": '<list><npc id="100" name="A" type="Folk" level="1"/></list>',
    "stats/items/i.xml": '<list><item id="57" type="EtcItem" name="Adena"/></list>',
    "stats/skills/s.xml": '<list><skill id="4000" levels="3" name="S"/></list>',
    "zones/z.xml": '<list><zone id="70050" type="NoRestartZone" name="nr"/></list>',
    "Doors.xml": '<list><door id="5"/></list>',
}


def java(body, name="T", extra=""):
    return f"package ai.t;\npublic class {name} extends Script\n{{\n{extra}\n{body}\n}}\n"


class Scripts(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        (self.tmp / "tools").mkdir()
        shutil.copy(GAME / "tools" / "quest_validator.py", self.tmp / "tools" / "quest_validator.py")

    def tearDown(self):
        shutil.rmtree(self.tmp)

    def run_check(self, scripts=None, data=None, check=None):
        """scripts: {relative path under data/scripts: text}; data: {path under data/: text}. Returns the findings of `check`."""
        root = self.tmp / "dist" / "game" / "data"
        for rel, text in {**BASE, **(data or {})}.items():
            p = root / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text)
        for rel, text in (scripts or {}).items():
            p = root / "scripts" / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text)
        return [f for f in check_scripts.scan(Index(self.tmp)) if f["check"] == check]

    def test_missing_html(self):
        bad = java('public String onTalk(Npc npc, Player p) { return "gone.htm"; }')
        good = java('public String onTalk(Npc npc, Player p) { return "here.htm"; }')
        self.assertEqual(len(self.run_check({"ai/t/T.java": bad}, check="MISSING_HTML")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": good, "ai/t/here.htm": "<html/>"}, check="MISSING_HTML"), [])

    def test_npc_page_missing(self):
        body = 'public T() { addTalkId(100); }\npublic String onFirstTalk(Npc npc, Player p) { return npc.getId() + "-01.htm"; }'
        self.assertEqual(len(self.run_check({"ai/t/T.java": java(body)}, check="NPC_PAGE_MISSING")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": java(body), "ai/t/100-01.htm": "<html/>"}, check="NPC_PAGE_MISSING"), [])

    def test_npc_page_with_data_prefix(self):
        body = 'public T() { addTalkId(101); }\npublic String onTalk(Npc npc, Player p) { return "data/html/default/" + npc.getId() + ".htm"; }'
        self.assertEqual(len(self.run_check({"ai/u/T.java": java(body)}, check="NPC_PAGE_MISSING")), 1)
        self.assertEqual(self.run_check({"ai/u/T.java": java(body)}, data={"html/default/101.htm": "<html/>"}, check="NPC_PAGE_MISSING"), [])

    def test_link_target(self):
        page = '<a action="bypass -h Script Nope go">x</a>'
        good = '<a action="bypass -h Script T go">x</a>'
        t = java('public String onEvent(String event, Npc n, Player p) { return "go".equals(event) ? "a" : null; }')
        self.assertEqual(len(self.run_check({"ai/t/T.java": t}, {"html/p.htm": page}, "LINK_TARGET")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": t}, {"html/p.htm": good}, "LINK_TARGET"), [])

    def test_link_event_unhandled(self):
        t = java('public String onEvent(String event, Npc n, Player p) { switch (event) { case "go": return "a"; } return null; }')
        bad = '<a action="bypass -h Script T stop">x</a>'
        good = '<a action="bypass -h Script T go">x</a>'
        self.assertEqual(len(self.run_check({"ai/t/T.java": t}, {"html/p.htm": bad}, "LINK_EVENT_UNHANDLED")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": t}, {"html/p.htm": good}, "LINK_EVENT_UNHANDLED"), [])
        pref = java('public String onEvent(String event, Npc n, Player p) { return event.equals(npc.getId() + "-02.html") ? event : null; }')
        self.assertEqual(self.run_check({"ai/t/T.java": pref}, {"html/p.htm": '<a action="bypass Script T 100-02.html">x</a>'}, "LINK_EVENT_UNHANDLED"), [])

    def test_link_event_file(self):
        t = java("public String onEvent(String event, Npc n, Player p) { return event; }")
        link = '<a action="bypass Script T a.htm">x</a>'
        self.assertEqual(len(self.run_check({"ai/t/T.java": t}, {"html/p.htm": link}, "LINK_EVENT_FILE")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": t, "ai/t/a.htm": "<html/>"}, {"html/p.htm": link}, "LINK_EVENT_FILE"), [])

    def test_link_double_h(self):
        t = java('public String onEvent(String event, Npc n, Player p) { return "go".equals(event) ? "a" : null; }')
        self.assertEqual(len(self.run_check({"ai/t/T.java": t}, {"html/p.htm": '<a action="bypass -h bypass -h Script T go">x</a>'}, "LINK_DOUBLE_H")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": t}, {"html/p.htm": '<a action="bypass -h Script T go">x</a>'}, "LINK_DOUBLE_H"), [])

    def test_timer(self):
        ev = 'public String onEvent(String event, Npc n, Player p) { switch (event) { case "GOOD": return null; } return null; }'
        bad = java('void a() { startQuestTimer("BAD", 1, null, null); }\n' + ev)
        good = java('void a() { startQuestTimer("GOOD", 1, null, null); }\n' + ev)
        self.assertEqual(len(self.run_check({"ai/t/T.java": bad}, check="TIMER_UNHANDLED")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": good}, check="TIMER_UNHANDLED"), [])
        pre = 'void a() { startQuestTimer("Kick" + 5, 1, null, null); }\n'
        self.assertEqual(len(self.run_check({"ai/t/T.java": java(pre + ev)}, check="TIMER_UNHANDLED")), 1)
        ok = pre + 'public String onEvent(String event, Npc n, Player p) { if (event.startsWith("Kick")) { return null; } return null; }'
        self.assertEqual(self.run_check({"ai/t/T.java": java(ok)}, check="TIMER_UNHANDLED"), [])
        ignored = 'void a() { startQuestTimer("ANY", 1, null, null); }\npublic String onEvent(String e, Npc n, Player p) { n.deleteMe(); return super.onEvent(e, n, p); }'
        self.assertEqual(self.run_check({"ai/t/T.java": java(ignored)}, check="TIMER_UNHANDLED"), [])

    def test_unknown_npc(self):
        bad = java("public T() { addKillId(100, 999); }")
        good = java("public T() { addKillId(100); }")
        self.assertEqual(len(self.run_check({"ai/t/T.java": bad}, check="UNKNOWN_NPC")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": good}, check="UNKNOWN_NPC"), [])

    def test_unknown_item(self):
        bad = java("void a(Player p) { giveItems(p, 8888, 1); }")
        good = java("void a(Player p) { giveItems(p, 57, 1); }")
        self.assertEqual(len(self.run_check({"ai/t/T.java": bad}, check="UNKNOWN_ITEM")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": good}, check="UNKNOWN_ITEM"), [])

    def test_unknown_door(self):
        bad = java("void a() { DoorData.getInstance().getDoor(6).openMe(); }")
        good = java("void a() { DoorData.getInstance().getDoor(5).openMe(); }")
        self.assertEqual(len(self.run_check({"ai/t/T.java": bad}, check="UNKNOWN_DOOR")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": good}, check="UNKNOWN_DOOR"), [])

    def test_unknown_zone(self):
        bad = java("void a() { ZoneManager.getInstance().getZoneById(70050, PeaceZone.class); }")
        good = java("void a() { ZoneManager.getInstance().getZoneById(70050, NoRestartZone.class); }")
        self.assertEqual(len(self.run_check({"ai/t/T.java": bad}, check="UNKNOWN_ZONE")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": good}, check="UNKNOWN_ZONE"), [])

    def test_unknown_skill(self):
        bad = java("void a() { SkillData.getInstance().getSkill(4000, 4); }")
        good = java("void a() { SkillData.getInstance().getSkill(4000, 3); }")
        self.assertEqual(len(self.run_check({"ai/t/T.java": bad}, check="UNKNOWN_SKILL")), 1)
        self.assertEqual(self.run_check({"ai/t/T.java": good}, check="UNKNOWN_SKILL"), [])
        wrapped = java("void a() { SkillData\n\t\t.getInstance()\n\t\t.getSkill(4000, 4); }")
        self.assertEqual(len(self.run_check({"ai/t/T.java": wrapped}, check="UNKNOWN_SKILL")), 1)


if __name__ == "__main__":
    unittest.main()
