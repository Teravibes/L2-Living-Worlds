import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent / "tools" / "data_validators"
sys.path.insert(0, str(HERE))
from index import Index  # noqa: E402

spec = importlib.util.spec_from_file_location("check_economy", HERE / "check_economy.py")
ce = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ce)

ITEMS = """<list>
<item id="57" name="Adena" type="EtcItem"><set name="price" val="1"/><set name="is_sellable" val="false"/></item>
<item id="100" name="Gem" type="EtcItem"><set name="price" val="1000"/></item>
<item id="101" name="Ring" type="EtcItem"><set name="price" val="10000"/></item>
<item id="102" name="Cursed" type="EtcItem"><set name="price" val="10000"/><set name="is_sellable" val="false"/></item>
</list>"""


def game(buylists=None, multisells=None):
    d = Path(tempfile.mkdtemp())
    data = d / "dist" / "game" / "data"
    for sub, files in (("buylists", buylists or {}), ("multisell", multisells or {})):
        (data / sub).mkdir(parents=True)
        for name, text in files.items():
            (data / sub / name).write_text(text)
    (data / "stats" / "items").mkdir(parents=True)
    (data / "stats" / "items" / "i.xml").write_text(ITEMS)
    (data / "MerchantPriceConfig.xml").write_text('<m><priceConfig id="0" baseTax="10"/></m>')
    return d


def buylist(items):
    return "<list>" + "".join(items) + "<npcs><npc>1</npc></npcs></list>"


def multisell(entries):
    return "<list><npcs><npc>1</npc></npcs>" + "".join(entries) + "</list>"


def entry(ings, prods):
    return "<item>" + "".join(f'<ingredient id="{i}" count="{c}"/>' for i, c in ings) + "".join(f'<production id="{i}" count="{c}"/>' for i, c in prods) + "</item>"


def run(d, check):
    return [f for f in ce.scan(Index(d)) if f["check"] == check]


class T(unittest.TestCase):
    def test_arbitrage(self):
        self.assertEqual(len(run(game({"1.xml": buylist(['<item id="101" price="1000"/>'])}), "BUY_SELL_ARBITRAGE")), 1)
        self.assertEqual(run(game({"1.xml": buylist(['<item id="101"/>', '<item id="102" price="1"/>'])}), "BUY_SELL_ARBITRAGE"), [])

    def test_cb_list_without_npcs(self):
        bad = {"423.xml": "<list><item id=\"101\" price=\"4000\"/></list>"}
        ok = {"424.xml": "<list><item id=\"101\" price=\"4000\"/></list>"}
        self.assertEqual(len(run(game(bad), "BUY_SELL_ARBITRAGE")), 1)  # 4000 < 5000, no tax on list 423
        self.assertEqual(run(game(ok), "BUY_SELL_ARBITRAGE"), [])  # any other npc-less list is unreachable

    def test_profit(self):
        bad = multisell([entry([(57, 1000)], [(101, 1)])])
        good = multisell([entry([(57, 6000)], [(101, 1)])])
        self.assertEqual(len(run(game(multisells={"1.xml": bad}), "MULTISELL_PROFIT")), 0)  # 1 adena + 1 product: the loader raises the price (MultisellData.java:226)
        bad = multisell([entry([(57, 1000)], [(101, 1), (101, 1)])])
        self.assertEqual(len(run(game(multisells={"1.xml": bad}), "MULTISELL_PROFIT")), 1)
        self.assertEqual(run(game(multisells={"1.xml": good}), "MULTISELL_PROFIT"), [])

    def test_loop(self):
        loop = multisell([entry([(100, 1)], [(101, 1)]), entry([(101, 1)], [(100, 2)])])
        ok = multisell([entry([(100, 1)], [(101, 1)]), entry([(101, 1)], [(100, 1)])])
        self.assertEqual(len(run(game(multisells={"1.xml": loop}), "MULTISELL_LOOP")), 1)
        self.assertEqual(run(game(multisells={"1.xml": ok}), "MULTISELL_LOOP"), [])

    def test_zero_count(self):
        bad = multisell([entry([(57, 100)], [(101, 0)]), entry([(57, 0), (100, 0)], [(101, 1)])])
        ok = multisell([entry([(57, 100)], [(101, 1)])])
        self.assertEqual(len(run(game(multisells={"1.xml": bad}), "MULTISELL_ZERO_COUNT")), 4)
        self.assertEqual(run(game(multisells={"1.xml": ok}), "MULTISELL_ZERO_COUNT"), [])


if __name__ == "__main__":
    unittest.main()
