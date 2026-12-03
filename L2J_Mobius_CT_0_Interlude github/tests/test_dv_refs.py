"""Unit tests for tools/data_validators/check_refs.py: one case that fires and one that stays quiet per check, on a tiny fake game folder."""
import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent / "tools" / "data_validators"
sys.path.insert(0, str(HERE))
from index import Index  # noqa: E402

spec = importlib.util.spec_from_file_location("check_refs", HERE / "check_refs.py")
refs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(refs)

DATA = "dist/game/data/"
ITEMS = """<list>
<item id="57" type="EtcItem" name="Adena"/>
<item id="100" type="Weapon" name="Short Sword"/>
<item id="101" type="Weapon" name="Long Sword"/>
<item id="200" type="EtcItem" name="Recipe: Sword"><set name="handler" val="Recipes"/></item>
</list>"""
NPCS = '<list><npc id="1000" type="Monster" name="Wolf" level="1"/><npc id="2000" type="Folk" name="Teacher" level="1"/></list>'
SKILLS = '<list><skill id="100" levels="3" name="Power Strike"/><skill id="101" levels="1" name="Heal"/><skill id="102" levels="2" name="Weak Heal"/></list>'
HANDLERS = "// Item Handlers\n\t\t\tBook.class,\n\t\t\tRecipes.class,\n\t\t},\n"


def hits(files, check):
    """Run the module on the base fake game plus `files` (relative path -> text); the findings of one check."""
    with tempfile.TemporaryDirectory() as d:
        base = {DATA + "stats/items/00000.xml": ITEMS, DATA + "stats/npcs/1.xml": NPCS, DATA + "stats/skills/0.xml": SKILLS,
                DATA + "scripts/handlers/MasterHandler.java": HANDLERS}
        for rel, text in {**base, **files}.items():
            p = Path(d) / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text)
        refs._CACHE.clear()
        return [f for f in refs.scan(Index(d)) if f["check"] == check]


def npc(body):
    return {DATA + "stats/npcs/1.xml": f'<list><npc id="1000" type="Monster" name="Wolf" level="1">{body}</npc></list>'}


class Refs(unittest.TestCase):
    def test_drop_item_missing(self):
        self.assertEqual(len(hits(npc('<dropLists><drop><item id="999" chance="5"/></drop></dropLists>'), "DROP_ITEM_MISSING")), 1)
        self.assertEqual(len(hits(npc('<dropLists><drop><group chance="100"><item id="999" chance="5"/></group></drop></dropLists>'), "DROP_ITEM_MISSING")), 1)
        self.assertEqual(hits(npc('<dropLists><drop><item id="57" chance="5"/></drop></dropLists>'), "DROP_ITEM_MISSING"), [])

    def test_drop_group_sum(self):
        over = '<dropLists><drop><group chance="100"><item id="57" chance="60"/><item id="100" chance="60"/></group></drop></dropLists>'
        under = '<dropLists><drop><group chance="100"><item id="57" chance="70"/></group></drop></dropLists>'
        self.assertEqual(hits(npc(over), "DROP_GROUP_SUM"), [])  # DropGroupIndependentRolls defaults to true: harmless
        self.assertEqual(len(hits({**npc(over), "dist/game/config/Rates.ini": "DropGroupIndependentRolls = False\n"}, "DROP_GROUP_SUM")), 1)
        self.assertEqual(hits({**npc(under), "dist/game/config/Rates.ini": "DropGroupIndependentRolls = False\n"}, "DROP_GROUP_SUM"), [])

    def test_xml_parse(self):
        bad = hits({DATA + "multisell/9.xml": "<list>\n<item></list>"}, "XML_PARSE")
        self.assertEqual([(f["key"], f["line"]) for f in bad], [("multisell/9.xml", 2)])
        self.assertEqual(hits({DATA + "multisell/9.xml": "<list/>"}, "XML_PARSE"), [])

    def test_npc_skill_missing(self):
        self.assertEqual(len(hits(npc('<skillList><skill id="999" level="1"/></skillList>'), "NPC_SKILL_MISSING")), 1)
        self.assertEqual(len(hits(npc('<skillList><skill id="100" level="9"/></skillList>'), "NPC_SKILL_MISSING")), 1)  # above its 3 levels
        self.assertEqual(hits(npc('<skillList><skill id="100" level="3"/></skillList>'), "NPC_SKILL_MISSING"), [])

    def test_multisell(self):
        bad = {DATA + "multisell/1.xml": '<list><npcs><npc>4242</npc></npcs><item><ingredient id="999" count="1"/><production id="100" count="1"/></item></list>'}
        good = {DATA + "multisell/1.xml": '<list><npcs><npc>1000</npc></npcs><item><ingredient id="-100" count="1"/><production id="100" count="1"/></item></list>'}
        self.assertEqual(len(hits(bad, "MULTISELL_ITEM_MISSING")), 1)
        self.assertEqual(len(hits(bad, "MULTISELL_NPC_MISSING")), 1)
        self.assertEqual(hits(good, "MULTISELL_ITEM_MISSING"), [])
        self.assertEqual(hits(good, "MULTISELL_NPC_MISSING"), [])

    def test_buylist(self):
        bad = {DATA + "buylists/1.xml": '<list><npcs><npc>4242</npc></npcs><item id="999" price="1"/></list>'}
        good = {DATA + "buylists/1.xml": '<list><npcs><npc>2000</npc></npcs><item id="100" price="1"/></list>'}
        self.assertEqual(len(hits(bad, "BUYLIST_ITEM_MISSING")), 1)
        self.assertEqual(len(hits(bad, "BUYLIST_NPC_MISSING")), 1)
        self.assertEqual(hits(good, "BUYLIST_ITEM_MISSING"), [])
        self.assertEqual(hits(good, "BUYLIST_NPC_MISSING"), [])

    def test_skilltree(self):
        def tree(rows):
            return {DATA + "stats/players/skillTrees/a.xml": f'<list><skillTree type="classSkillTree" classId="1" parentClassId="0">{rows}</skillTree></list>',
                    DATA + "stats/players/skillTrees/p.xml": '<list><skillTree type="classSkillTree" classId="0">'
                    '<skill skillName="Power Strike" skillId="100" skillLevel="1"/></skillTree></list>'}
        sk = lambda i, lv, n: f'<skill skillName="{n}" skillId="{i}" skillLevel="{lv}"/>'
        self.assertEqual(len(hits(tree(sk(999, 1, "Nope")), "SKILLTREE_SKILL_MISSING")), 1)
        self.assertEqual(hits(tree(sk(100, 2, "Power Strike")), "SKILLTREE_SKILL_MISSING"), [])
        # skillName is the name of another skill: a typo'd id; a per-level label is not
        self.assertEqual(len(hits(tree(sk(100, 1, "Heal")), "SKILLTREE_NAME_MISMATCH")), 1)
        self.assertEqual(hits(tree(sk(100, 1, "Power Strike Level Label")), "SKILLTREE_NAME_MISMATCH"), [])
        # level 3 with level 2 nowhere in the chain (level 1 is in the parent tree)
        self.assertEqual(len(hits(tree(sk(100, 3, "Power Strike")), "SKILLTREE_LEVEL_GAP")), 1)
        self.assertEqual(hits(tree(sk(100, 2, "Power Strike") + sk(100, 3, "Power Strike")), "SKILLTREE_LEVEL_GAP"), [])

    def test_armorset(self):
        bad = {DATA + "stats/armorsets/a.xml": '<list><set id="1"><chest id="100"/><legs id="999"/><skill id="999" level="1"/></set></list>'}
        good = {DATA + "stats/armorsets/a.xml": '<list><set id="1"><chest id="100"/><legs id="101"/><skill id="101" level="1"/></set></list>'}
        self.assertEqual(len(hits(bad, "ARMORSET_REF_MISSING")), 2)
        self.assertEqual(hits(good, "ARMORSET_REF_MISSING"), [])

    def test_recipes(self):
        rec = lambda body: {DATA + "Recipes.xml": f"<list>{body}</list>"}
        ok = '<item id="1" recipeId="200" name="x"><ingredient id="57" count="1"/><production id="100" count="1"/></item>'
        self.assertEqual(hits(rec(ok), "RECIPE_REF_MISSING"), [])
        self.assertEqual(len(hits(rec(ok.replace('recipeId="200"', 'recipeId="999"')), "RECIPE_REF_MISSING")), 1)  # recipe item missing
        self.assertEqual(len(hits(rec(ok.replace('recipeId="200"', 'recipeId="100"')), "RECIPE_REF_MISSING")), 1)  # item without handler Recipes
        self.assertEqual(len(hits(rec(ok + ok.replace('id="1"', 'id="2"')), "RECIPE_REF_MISSING")), 1)  # same recipe item twice
        self.assertEqual(len(hits(rec(ok.replace('recipeId="200"', 'recipeId="100"')), "RECIPE_ORPHAN_ITEM")), 1)  # item 200 has the handler, nothing names it
        self.assertEqual(hits(rec(ok), "RECIPE_ORPHAN_ITEM"), [])

    def test_item_skill_and_handler(self):
        def items(body):
            return {DATA + "stats/items/00000.xml": f'<list><item id="100" type="EtcItem" name="Short Sword">{body}</item></list>'}
        self.assertEqual(len(hits(items('<skills><skill id="999" level="1"/></skills>'), "ITEM_SKILL_MISSING")), 1)
        self.assertEqual(hits(items('<skills><skill id="101" level="1"/></skills>'), "ITEM_SKILL_MISSING"), [])
        self.assertEqual(len(hits(items('<set name="handler" val="NoSuchHandler"/>'), "ITEM_HANDLER_UNKNOWN")), 1)
        self.assertEqual(hits(items('<set name="handler" val="Book"/>'), "ITEM_HANDLER_UNKNOWN"), [])

    def test_data_ref(self):
        bad = {DATA + "stats/hennaList.xml": '<list><henna dyeId="1" dyeItemId="999"/></list>'}
        good = {DATA + "stats/hennaList.xml": '<list><henna dyeId="1" dyeItemId="100"/></list>'}
        self.assertEqual(len(hits(bad, "DATA_REF_MISSING")), 1)
        self.assertEqual(hits(good, "DATA_REF_MISSING"), [])
        pet = lambda lv: {DATA + "PetSkillData.xml": f'<list><skill npcId="1000" skillId="100" skillLevel="{lv}"/></list>'}
        self.assertEqual(hits(pet(0), "DATA_REF_MISSING"), [])
        self.assertEqual(len(hits(pet(9), "DATA_REF_MISSING")), 1)

    def test_name_mismatch(self):
        def ms(comment):
            return {DATA + "multisell/1.xml": f'<list><npcs><npc>2000</npc></npcs><item><ingredient id="57" count="1"/>\n<!-- {comment} -->\n<production id="100" count="1"/></item></list>'}
        self.assertEqual(len(hits(ms("Long Sword"), "NAME_MISMATCH")), 1)  # id 100 is Short Sword, the comment names item 101
        self.assertEqual(hits(ms("Short Sword"), "NAME_MISMATCH"), [])
        self.assertEqual(hits(ms("some description"), "NAME_MISMATCH"), [])


if __name__ == "__main__":
    unittest.main()
