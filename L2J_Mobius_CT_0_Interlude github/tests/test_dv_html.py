"""check_html: one page that must fire and one that must stay quiet, per check, on a minimal fake game folder."""
import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent / "tools" / "data_validators"
sys.path.insert(0, str(HERE))
from index import Index  # noqa: E402

_spec = importlib.util.spec_from_file_location("check_html", HERE / "check_html.py")
check_html = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(check_html)

INST = "java/org/l2jmobius/gameserver/model/actor/instance"
HANDLERS = '''public class H implements IBypassHandler { private static final String[] COMMANDS = { "Chat", "Buy", "Sell", "Link", "multisell", "exc_multisell", "Wear", "Loto" }; }'''
LINK = 'static { VALID_LINKS.add("common/ok.htm"); VALID_LINKS.add("common/nofile.htm"); }'
DIR = 'public String getHtmlPath(int npcId, int value) { return "data/html/%s/" + npcId; }'
TELEPORTER = 'public class Teleporter extends Merchant { public void onBypassFeedback(Player p, String command) { switch (st.nextToken()) { case "showTeleports": case "teleport": break; } } ' + DIR % "teleporter" + " }"
DOORMAN = 'public class Doorman extends Folk { public void onBypassFeedback(Player p, String command) { if (command.startsWith("Chat")) { } else if (command.startsWith("tele")) { } } }'


def npc(i, typ):
    return f'<npc id="{i}" type="{typ}" name="n{i}" level="1"/>'


class Fake:
    def __init__(self, tmp):
        self.g = Path(tmp)
        self.put("java/org/l2jmobius/gameserver/model/actor/Npc.java", "public class Npc {}")
        for name, src in {"Folk": "public class Folk extends Npc {}", "Merchant": "public class Merchant extends Folk { " + DIR % "merchant" + " }", "Teleporter": TELEPORTER, "Doorman": DOORMAN}.items():
            self.put(f"{INST}/{name}.java", src)
        self.put("dist/game/data/scripts/handlers/bypass/npc/H.java", HANDLERS)
        self.put("dist/game/data/scripts/handlers/bypass/npc/Link.java", LINK)
        self.put("dist/game/data/stats/npcs/1.xml", "<list>" + npc(100, "Folk") + npc(200, "Merchant") + npc(300, "Teleporter") + npc(400, "Doorman") + "</list>")
        self.put("dist/game/data/multisell/5.xml", "<list><npcs><npc>200</npc></npcs></list>")
        self.put("dist/game/data/multisell/6.xml", "<list><npcs><npc>999</npc></npcs></list>")
        self.put("dist/game/data/buylists/7.xml", "<list><npcs><npc>200</npc></npcs></list>")
        self.put("dist/game/data/teleporters/300.xml", '<list><npc id="300"><teleport type="NORMAL"><location x="1" y="1" z="1"/></teleport></npc></list>')
        self.put("dist/game/data/teleporters/400.xml", '<list><npc id="400"><teleport type="OTHER"><location x="1" y="1" z="1"/></teleport></npc></list>')
        self.put("dist/game/data/html/common/ok.htm", "x")

    def put(self, rel, text):
        p = self.g / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text)

    def page(self, rel, *actions):
        self.put("dist/game/data/html/" + rel, "<html><body>" + "".join(f'<a action="{a}">x</a>' for a in actions) + "</body></html>")

    def hits(self):
        return {(f["check"], f["key"].split(":", 1)[1]) for f in check_html.scan(Index(self.g))}


def b(cmd):
    return f"bypass -h npc_%objectId%_{cmd}"


class HtmlChecks(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.fk = Fake(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_bypass_not_cached(self):
        self.fk.page("merchant/200.htm", b("Chat 0"))
        self.assertNotIn("BYPASS_NOT_CACHED", {c for c, _ in self.fk.hits()})
        self.fk.put("dist/game/data/html/merchant/200-1.htm", '<a action = "bypass -h npc_%objectId%_Chat 0">x</a>')
        self.assertIn("BYPASS_NOT_CACHED", {c for c, _ in self.fk.hits()})

    def test_npc_bypass_form(self):
        self.fk.page("merchant/200.htm", "bypass -h npc_12_Chat 1")
        self.assertIn("NPC_BYPASS_FORM", {c for c, _ in self.fk.hits()})
        self.fk.page("merchant/200.htm", b("Chat 0"))
        self.assertNotIn("NPC_BYPASS_FORM", {c for c, _ in self.fk.hits()})

    def test_chat_page_missing(self):
        self.fk.page("merchant/200.htm", b("Chat 3"))
        self.assertIn("CHAT_PAGE_MISSING", {c for c, _ in self.fk.hits()})
        self.fk.page("merchant/200-3.htm", "x")
        self.assertNotIn("CHAT_PAGE_MISSING", {c for c, _ in self.fk.hits()})

    def test_chat_page_missing_default_dir(self):
        self.fk.page("default/100.htm", b("Chat 2"))
        self.assertIn("CHAT_PAGE_MISSING", {c for c, _ in self.fk.hits()})
        self.fk.page("default/100-2.htm", "x")
        self.assertNotIn("CHAT_PAGE_MISSING", {c for c, _ in self.fk.hits()})

    def test_chat_n_ignored(self):
        self.fk.page("doorman/400.htm", b("Chat 2"))
        self.assertIn("CHAT_N_IGNORED", {c for c, _ in self.fk.hits()})
        self.fk.page("doorman/400.htm", b("Chat 0"))
        self.assertNotIn("CHAT_N_IGNORED", {c for c, _ in self.fk.hits()})

    def test_link_blank(self):
        self.fk.page("common/p.htm", b("Link common/other.htm"), b("Link common/nofile.htm"))
        self.assertEqual(len([1 for c, _ in self.fk.hits() if c == "LINK_BLANK"]), 2)
        self.fk.page("common/p.htm", b("Link common/ok.htm"))
        self.assertNotIn("LINK_BLANK", {c for c, _ in self.fk.hits()})

    def test_multisell(self):
        self.fk.page("merchant/200.htm", b("multisell 5"))
        self.assertNotIn("MULTISELL_BAD", {c for c, _ in self.fk.hits()})
        self.fk.page("merchant/200.htm", b("multisell 6"), b("multisell 77"))
        self.assertEqual(len([1 for c, _ in self.fk.hits() if c == "MULTISELL_BAD"]), 2)

    def test_buy_sell_wear(self):
        self.fk.page("merchant/200.htm", b("Buy 7"), b("Sell"), b("Wear 7"))
        self.assertFalse({"BUY_BAD", "SELL_NOT_MERCHANT", "WEAR_BAD"} & {c for c, _ in self.fk.hits()})
        self.fk.page("merchant/200.htm", b("Buy 8"), b("Wear 8"))
        self.fk.page("default/100.htm", b("Buy 7"), b("Sell"))
        hits = {c for c, _ in self.fk.hits()}
        self.assertTrue({"BUY_BAD", "SELL_NOT_MERCHANT", "WEAR_BAD"} <= hits)

    def test_loto(self):
        self.fk.page("merchant/200.htm", b("Loto 0"))
        self.assertIn("LOTO_PAGE_MISSING", {c for c, _ in self.fk.hits()})
        self.fk.page("merchant/200-1.htm", "x")
        self.assertNotIn("LOTO_PAGE_MISSING", {c for c, _ in self.fk.hits()})

    def test_teleport(self):
        self.fk.page("teleporter/300.htm", b("showTeleports"), b("teleport NORMAL 0"))
        self.fk.page("doorman/400.htm", b("tele 0"))
        self.assertNotIn("TELEPORT_BAD", {c for c, _ in self.fk.hits()})
        self.fk.page("teleporter/300.htm", b("showTeleports X"), b("teleport NORMAL 4"), b("teleport NORMAL"), b("teleport NORMAL -1"))
        self.fk.page("doorman/400.htm", b("tele 3"))
        self.assertEqual(len([1 for c, _ in self.fk.hits() if c == "TELEPORT_BAD"]), 5)

    def test_command_unhandled(self):
        self.fk.page("default/100.htm", b("showTeleports"))
        self.fk.page("merchant/200.htm", b("nosuchcommand"))
        hits = self.fk.hits()
        self.assertEqual(len([1 for c, _ in hits if c == "COMMAND_UNHANDLED"]), 2)
        self.fk.page("default/100.htm", b("Chat 0"))
        self.fk.page("merchant/200.htm", b("Link common/ok.htm"))
        self.assertNotIn("COMMAND_UNHANDLED", {c for c, _ in self.fk.hits()})

    def test_command_unknown(self):
        self.fk.page("common/p.htm", "bypass -h nosuch 1")
        self.assertIn("COMMAND_UNKNOWN", {c for c, _ in self.fk.hits()})
        self.fk.page("common/p.htm", "bypass -h Buy 1", "bypass admin_x", "bypass _bbshome")
        self.assertNotIn("COMMAND_UNKNOWN", {c for c, _ in self.fk.hits()})

    def test_dead_default_page_skipped(self):
        self.fk.page("default/200.htm", b("Chat 9"))  # a Merchant's page in default/: no live NPC resolves it
        self.assertEqual(self.fk.hits(), set())


if __name__ == "__main__":
    unittest.main()
