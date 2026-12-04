"""Each quest_validator check fires on one bad case and stays quiet on the matching good case (fake game folder in a tempdir)."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

_spec = importlib.util.spec_from_file_location("quest_validator", Path(__file__).resolve().parent.parent / "tools" / "quest_validator.py")
qv = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(qv)

JAVA = """public class Q00001_Test extends Quest
{
	private static final int NPC = 100;
	private static final int NPC2 = 101;
	private static final int ITEM = 200;
	%(consts)s
	public Q00001_Test()
	{
		super(1, "Test");
		%(ctor)s
	}
	public String onEvent(String event, Npc npc, Player player)
	{
		String htmltext = %(start)s;
		switch (event)
		{
			%(cases)s
		}
		return htmltext;
	}
	public String onTalk(Npc npc, Player player)
	{
		%(talk)s
		return "100-01.htm";
	}
	public void onKill(Npc npc, Player player, boolean isPet)
	{
		%(kill)s
	}
}
"""
BASE = dict(consts="", ctor="addStartNpc(NPC); addTalkId(NPC);", start="event", cases="", kill="",
            talk="final QuestState st = getQuestState(player, true);", html={"100-01.htm": "<html>hi</html>"})


def run(**over):
    """Check names the validator reports for the base quest with the given parts replaced."""
    p = {**BASE, **over}
    with tempfile.TemporaryDirectory() as tmp:
        game = Path(tmp)
        quest = game / "dist/game/data/scripts/quests/Q00001_Test"
        for rel, text in {"stats/npcs/a.xml": '<list><npc id="100"/><npc id="101"/></list>',
                          "stats/items/a.xml": '<list><item id="200"/><item id="201"/><item id="202"/></list>'}.items():
            f = game / "dist/game/data" / rel
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_text(text)
        quest.mkdir(parents=True)
        (quest / "Q00001_Test.java").write_text(JAVA % p)
        for name, text in p["html"].items():
            (quest / name).write_text(text)
        return {f["check"] for f in qv.scan(game)}


def link(target, event, label="Go"):
    return {"100-01.htm": f'<html><a action="bypass -h Script {target} {event}">{label}</a></html>'}


CASES = {
    "MISSING_HTML": ({"html": {}}, {}),
    "BYPASS_TARGET": ({"html": link("q00001_test", "go"), "cases": 'case "go": { break; }'}, {"html": link("Q00001_Test", "go"), "cases": 'case "go": { break; }'}),
    "EVENT_UNHANDLED": ({"html": link("Q00001_Test", "go")}, {"html": link("Q00001_Test", "go"), "cases": 'case "go": { break; }'}),
    "QUIT_NO_HANDLER": ({"html": {**link("Q00001_Test", "quit.htm", "I quit."), "quit.htm": "<html>bye</html>"}},
                        {"html": {**link("Q00001_Test", "quit.htm", "I quit."), "quit.htm": "<html>bye</html>"}, "cases": 'case "quit.htm": { break; }'}),
    "MEMO_NEVER_SET": ({"talk": BASE["talk"] + " st.getMemoState();"}, {"talk": BASE["talk"] + " st.getMemoState(); st.setMemoState(1);"}),
    "NO_START_STATE": ({"talk": "player.getQuestState(getName());"}, {}),
    "UNKNOWN_NPC": ({"ctor": BASE["ctor"] + " addKillId(999);"}, {"ctor": BASE["ctor"] + " addKillId(NPC2);"}),
    "UNKNOWN_ITEM": ({"talk": BASE["talk"] + " giveItems(player, 9999, 1);"}, {"talk": BASE["talk"] + " giveItems(player, ITEM, 1);"}),
    "BRANCH_NOT_REGISTERED": ({"talk": BASE["talk"] + " switch (npc.getId()) { case NPC: { break; } case NPC2: { break; } }"},
                              {"ctor": BASE["ctor"] + " addTalkId(NPC2);", "talk": BASE["talk"] + " switch (npc.getId()) { case NPC: { break; } case NPC2: { break; } }"}),
    "TIMER_UNHANDLED": ({"start": '"x"', "talk": BASE["talk"] + ' startQuestTimer("tick", 1000, null, player);'},
                        {"start": '"x"', "talk": BASE["talk"] + ' startQuestTimer("tick", 1000, null, player);', "cases": 'case "tick": { break; }'}),
    "REWARD_MULTIPLIED": ({"ctor": BASE["ctor"] + " registerQuestItems(ITEM);", "talk": BASE["talk"] + " if (getQuestItemsCount(player, ITEM) == 5) { rewardItems(player, ITEM, 1); }"},
                           {"ctor": BASE["ctor"] + " registerQuestItems(ITEM);", "talk": BASE["talk"] + " if (getQuestItemsCount(player, ITEM) == 5) { giveItems(player, ITEM, 1); }"}),
}
_PKILL = "final QuestState q = getRandomPartyMemberState(player, 1, 3, npc); if (q != null) { %s }"
CASES["PARTY_ITEM_TO_KILLER"] = ({"kill": _PKILL % "giveItems(player, ITEM, 1);"}, {"kill": _PKILL % "giveItems(q.getPlayer(), ITEM, 1);"})
_KILLQ = "final QuestState q = getQuestState(player, false); if (q != null %s) { giveItems(player, ITEM, 1); }"
CASES["KILL_WITHOUT_STARTED"] = ({"kill": _KILLQ % ""}, {"kill": _KILLQ % "&& q.isStarted()"})
# Q223 shape: the LETO_LIZARDMAN case hands out a ROAD_RATMAN_HEAD, named after the ROAD_SCAVENGER group.
_KILL = "switch (npc.getId()) { case LETO_LIZARDMAN: { giveItems(player, %s, 1); break; } case ROAD_SCAVENGER: { giveItems(player, ROAD_SCAVENGER_HEAD, 1); break; } }"
_DROP = dict(consts="private static final int LETO_LIZARDMAN = 100, ROAD_SCAVENGER = 101, ROAD_RATMAN_HEAD = 200, ROAD_SCAVENGER_HEAD = 201, LETO_LIZARDMAN_FANG = 202;",
             ctor=BASE["ctor"] + " addKillId(LETO_LIZARDMAN, ROAD_SCAVENGER);")
CASES["DROP_NAME_MISMATCH"] = ({**_DROP, "kill": _KILL % "ROAD_RATMAN_HEAD"}, {**_DROP, "kill": _KILL % "LETO_LIZARDMAN_FANG"})


def run_story(exit_call):
    """Quest Q00025_Test (id < 200) with a completed branch and the given exitQuest call; returns the check names."""
    with tempfile.TemporaryDirectory() as tmp:
        game = Path(tmp)
        quest = game / "dist/game/data/scripts/quests/Q00025_Test"
        quest.mkdir(parents=True)
        (quest / "100-01.htm").write_text("<html>hi</html>")
        (quest / "Q00025_Test.java").write_text((JAVA % {**BASE, "talk": "final QuestState st = getQuestState(player, true); if (st.isCompleted()) { return getAlreadyCompletedMsg(player); } st.%s;" % exit_call}).replace("Q00001_Test", "Q00025_Test"))
        return {f["check"] for f in qv.scan(game)}


class QuestValidatorTest(unittest.TestCase):
    def test_base_quest_is_clean(self):
        self.assertEqual(run(), set())

    def test_each_check_fires_on_bad_and_not_on_good(self):
        self.assertEqual(set(CASES) | {"ONE_TIME_EXIT_REPEATABLE"}, set(qv.CHECKS) - {"BYPASS_EVENT_FILE"})
        for check, (bad, good) in CASES.items():
            with self.subTest(check=check):
                self.assertIn(check, run(**bad))
                self.assertNotIn(check, run(**good))

    def test_one_time_exit_repeatable(self):
        self.assertIn("ONE_TIME_EXIT_REPEATABLE", run_story("exitQuest(true, true)"))
        self.assertNotIn("ONE_TIME_EXIT_REPEATABLE", run_story("exitQuest(false, true)"))

    def test_spaced_action_attribute_is_read(self):
        html = {"100-01.htm": '<html><a action ="bypass -h Script Q00001_Test go">Go</a></html>'}
        self.assertIn("EVENT_UNHANDLED", run(html=html))
        self.assertNotIn("EVENT_UNHANDLED", run(html=html, cases='case "go": { break; }'))


if __name__ == "__main__":
    unittest.main()
