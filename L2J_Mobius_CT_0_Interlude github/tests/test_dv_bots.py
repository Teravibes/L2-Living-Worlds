"""Unit tests for tools/data_validators/check_bots.py: a minimal good game folder stays quiet, one mutation per check fires.
Run from the game folder: python3 -I -m unittest tests/test_dv_bots.py"""
import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent / "tools" / "data_validators"
sys.path.insert(0, str(HERE))
from index import Index  # noqa: E402

spec = importlib.util.spec_from_file_location("check_bots", HERE / "check_bots.py")
cb = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cb)

FILES = {
    "java/org/l2jmobius/gameserver/model/actor/enums/player/PlayerClass.java": "enum PlayerClass\n{\n\tFIGHTER(0, false, X, null),\n\tWARRIOR(1, false, X, FIGHTER),\n}\n",
    "java/org/l2jmobius/gameserver/managers/PhantomManager.java": "enum PartyRole\n{\n\tTANK(false, A, B),\n\tNUKER(true, A, B);\n\n\tfinal boolean mage;\n}\n",
    "java/org/l2jmobius/gameserver/model/actor/enums/creature/Race.java": "public enum Race\n{\n\tHUMAN,\n\tELF,\n}\n",
    "java/org/l2jmobius/gameserver/livingpop/Foo.java": "class Foo\n{\n\tstatic final int ESC_ID = 100; // Scroll\n\tvoid f(){ inv.getItemByItemId(ESC_ID); }\n}\n",
    "dist/game/data/stats/items/a.xml": '<list>\n<item id="100" type="EtcItem" name="Scroll"><set name="price" val="1"/></item>\n'
    '<item id="200" type="Armor" name="Plate Armor"><set name="bodypart" val="chest"/><set name="crystal_type" val="D"/></item>\n'
    '<item id="300" type="EtcItem" name="Recipe: Plate"><set name="recipe_id" val="1"/></item></list>',
    "dist/game/data/stats/npcs/a.xml": '<list><npc id="1000" name="Gatekeeper" type="Folk"/><npc id="2000" name="Wolf" type="Monster" level="5"/><npc id="3000" name="Walker" type="Folk"/><npc id="4000" name="Lost" type="Monster"/></list>',
    "dist/game/data/stats/skills/a.xml": '<list><skill id="3" levels="2" name="Power Strike"/><skill id="4" levels="1" name="Nuke"/></list>',
    "dist/game/data/stats/players/skillTrees/a.xml": '<list><skillTree type="classSkillTree" classId="1" parentClassId="0"><skill skillId="3" skillLevel="1"/></skillTree></list>',
    "dist/game/data/stats/armorsets/a.xml": '<list><set id="1"><chest id="200"/></set></list>',
    "dist/game/data/Recipes.xml": '<list><item id="1" recipeId="300"><ingredient id="100" count="1"/><production id="200" count="1"/></item></list>',
    "dist/game/data/Doors.xml": '<list><door id="555"/></list>',
    "dist/game/data/spawns/a.xml": '<list enabled="true"><spawn><territory minZ="0" maxZ="1"><node x="0" y="0"/><node x="100" y="0"/><node x="100" y="100"/></territory><npc id="2000" count="3" respawnDelay="1"/></spawn>'
    '<spawn><npc id="1000" x="10" y="20" z="30" respawnDelay="1"/><npc id="3000" x="5" y="6" z="7" respawnDelay="1"/></spawn></list>',
    "dist/game/data/PhantomPlaystyles.xml": '<list><playstyle name="W" classIds="1"><skill id="3" name="Power Strike" use="ROTATION"/></playstyle></list>',
    "dist/game/data/SchemeBufferSkills.xml": '<list><category type="Buffs"><buff id="3" level="1" price="0" desc="x"/> <!-- Power Strike --></category></list>',
    "dist/game/data/SellBuffData.xml": '<list><skill id="3"/> <!-- Power Strike --></list>',
    "dist/game/data/FakePlayerBehavior.xml": '<list><profile name="p" type="WANDER"/><population name="a" x="0" y="0" z="0" radius="1" count="1" minLevel="1" maxLevel="2" profile="p" race="elf" store="SELL"/></list>',
    "dist/game/data/Routes.xml": '<routes><route name="r" repeat="true" repeatStyle="cycle"><target id="3000" spawnX="5" spawnY="6" spawnZ="7"/></route></routes>',
    "dist/game/data/BotClans.xml": '<list><!-- <alliance name="X" leader="Nope"> --><settings pledgeCrestFile="p.dds" allyCrestFile="a.dds"/><clan key="A" name="Aa" crestSet="s1"/><clan key="B" name="Bb" crestSet="s1"/>'
    '<alliance name="Al" leader="A" crestSet="s1"><member clan="B"/></alliance></list>',
    "dist/game/data/crests/s1/p.dds": "x",
    "dist/game/data/crests/s1/a.dds": "x",
    "dist/game/modules/living-population/data/armor_ranks.tsv": "# c\nTANK\tD\t200\t100\t90\t# Plate Armor\n",
    "dist/game/modules/living-population/data/recipe_goals.tsv": "# c\n300\tD\t1\tTown\t# Recipe: Plate -> Plate\n",
    "dist/game/modules/living-population/data/zones.xml": '<zones><town name="Town" x="0" y="0" z="0"><gatekeeper npcId="1000" x="10" y="20" z="30"/><route town="Town" fee="1"/></town>'
    '<zone name="Z" minLevel="1" maxLevel="9" mobLevel="5.0"><spot x="1" y="1" z="1"/><monster npcId="2000" count="3"/></zone></zones>',
    "dist/game/modules/living-population/data/quests.xml": '<quests><quest id="1" name="q" npc="1000" minLevel="1" maxLevel="9"><step item="100" count="1"/><from npc="2000" chance="1"/></quest></quests>',
    "dist/game/modules/living-population/data/quest_places.xml": '<places><giver quest="1" town="Town" npc="1000" x="1" y="1"/><hunt zone="Z" npc="2000" count="1"/></places>',
    "dist/game/modules/living-population/data/town_walks.xml": '<list><town name="Town"><walk npcs="1000"><point x="1" y="1" z="1"/></walk></town></list>',
    "dist/game/modules/living-population/data/fight/quest_steps.tsv": "quest_id\tnpc_id\tmonster_ids\titem_id\tgives\ttakes\treward_items\tclass_id\n1\t1000\t2000\t100\t100:1\t100:1\t100:1\t1\n",
    "dist/game/modules/living-population/data/fight/siege_waves.tsv": "castle_id\tcastle\twave\tnpc_id\tdoor_hp\n1\tG\t1\t555\t10.0\n1\tG\t2\t1000\t0\n",
}
RAID_SQL = "(3000,5,6,7,0,1,1,1,1);\n"
PHANTOM_POP = '<list><population name="P" x="50" y="50" z="0" radius="10" count="1" minLevel="1" maxLevel="2" respawn="true"/></list>'


def make(tmp, **edits):
    for rel, text in {**FILES, "dist/game/data/PhantomPopulations.xml": PHANTOM_POP}.items():
        text = edits.get(rel, text)
        p = Path(tmp) / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text, encoding="utf-8")
    return Index(tmp)


def checks(**edits):
    with tempfile.TemporaryDirectory() as tmp:
        return {f["check"] for f in cb.scan(make(tmp, **edits))}


def swap(rel, old, new):
    text = {**FILES, "dist/game/data/PhantomPopulations.xml": PHANTOM_POP}[rel]
    assert old in text, old
    return {rel: text.replace(old, new)}


class BotsTest(unittest.TestCase):
    def test_good_is_quiet(self):
        self.assertEqual(checks(), set())

    def case(self, check, rel, old, new):
        self.assertIn(check, checks(**swap(rel, old, new)))

    def test_playstyle(self):
        r = "dist/game/data/PhantomPlaystyles.xml"
        self.case("PLAYSTYLE_SKILL_MISSING", r, 'id="3"', 'id="99"')
        self.case("PLAYSTYLE_NAME_MISMATCH", r, 'name="Power Strike"', 'name="Zzzz Qqqq"')
        self.case("PLAYSTYLE_CLASS_ROLE", r, 'classIds="1"', 'classIds="77"')
        self.case("PLAYSTYLE_CLASS_ROLE", r, 'classIds="1"', 'classIds="1" role="BOGUS"')
        self.case("PLAYSTYLE_UNLEARNABLE", r, 'id="3" name="Power Strike"', 'id="4" name="Nuke"')

    def test_self_closing_playstyle_does_not_swallow_next(self):
        r = "dist/game/data/PhantomPlaystyles.xml"
        xml = '<list><playstyle name="E" classIds="1"/><playstyle name="W2" classIds="1"><skill id="99" name="Zz"/></playstyle></list>'
        with tempfile.TemporaryDirectory() as tmp:
            msgs = [f["message"] for f in cb.scan(make(tmp, **{r: xml})) if f["check"] == "PLAYSTYLE_SKILL_MISSING"]
        self.assertEqual(len(msgs), 1)
        self.assertIn("'W2'", msgs[0])

    def test_bufflists(self):
        self.case("BUFFLIST_SKILL_MISSING", "dist/game/data/SchemeBufferSkills.xml", 'id="3" level="1"', 'id="3" level="9"')
        self.case("BUFFLIST_NAME_MISMATCH", "dist/game/data/SchemeBufferSkills.xml", "<!-- Power Strike -->", "<!-- Zzzz Qqqq -->")
        self.case("BUFFLIST_SKILL_MISSING", "dist/game/data/SellBuffData.xml", 'id="3"', 'id="99"')
        self.case("BUFFLIST_NAME_MISMATCH", "dist/game/data/SellBuffData.xml", "Power Strike", "Zzzz Qqqq")
        self.case("BUFFLIST_DUPLICATE", "dist/game/data/SchemeBufferSkills.xml", "</category>", '<buff id="3" level="2" price="0"/></category>')

    def test_fake_players_routes_clans(self):
        self.case("FPB_REF", "dist/game/data/FakePlayerBehavior.xml", 'profile="p"', 'profile="nope"')
        self.case("FPB_REF", "dist/game/data/FakePlayerBehavior.xml", 'race="elf"', 'race="gnome"')
        self.case("ROUTE_TARGET", "dist/game/data/Routes.xml", 'spawnX="5"', 'spawnX="9"')
        self.case("ROUTE_TARGET", "dist/game/data/Routes.xml", 'id="3000"', 'id="9999"')
        self.case("BOTCLAN_REF", "dist/game/data/BotClans.xml", 'member clan="B"', 'member clan="Q"')
        self.case("BOTCLAN_REF", "dist/game/data/BotClans.xml", 'crestSet="s1"/><clan key="B"', 'crestSet="none"/><clan key="B"')

    def test_tables(self):
        a, rg, q = "dist/game/modules/living-population/data/armor_ranks.tsv", "dist/game/modules/living-population/data/recipe_goals.tsv", "dist/game/modules/living-population/data/fight/"
        self.case("GEAR_RANK_ITEM", a, "\t200\t", "\t999\t")
        self.case("GEAR_RANK_ITEM", a, "TANK\tD", "TANK\tA")
        self.case("GEAR_RANK_ITEM", a, "\t100\t90", "\t100\tx90")
        self.case("RECIPE_GOAL", rg, "300\tD", "100\tD")
        self.case("RECIPE_GOAL", rg, "D\t1\tTown", "D\t1\tNowhere")
        self.case("QUEST_TSV_ID", q + "quest_steps.tsv", "\t2000\t", "\t2999\t")
        self.case("QUEST_TSV_ID", q + "siege_waves.tsv", "\t555\t10.0", "\t556\t10.0")

    def test_zones_spawns(self):
        z = "dist/game/modules/living-population/data/zones.xml"
        self.case("ZONES_REF", z, 'gatekeeper npcId="1000"', 'gatekeeper npcId="4444"')
        self.case("ZONES_REF", z, 'route town="Town"', 'route town="Ghost"')
        self.case("ZONES_NO_SPAWN", z, 'monster npcId="2000"', 'monster npcId="4000"')
        self.case("ZONES_NO_SPAWN", z, 'x="10" y="20" z="30"', 'x="11" y="20" z="30"')
        self.case("POPULATION_NO_MONSTER", "dist/game/data/PhantomPopulations.xml", 'x="50" y="50"', 'x="5000" y="5000"')

    def test_raid_table_spawn_counts(self):
        r = "dist/game/data/Routes.xml"
        bad = swap(r, 'id="3000" spawnX="5" spawnY="6" spawnZ="7"', 'id="2000" spawnX="5" spawnY="6" spawnZ="7"')
        self.assertIn("ROUTE_TARGET", checks(**bad))
        sql = "dist/db_installer/sql/game/raidboss_spawnlist.sql"
        FILES[sql] = "(2000,5,6,7,0,1,1,1,1);\n"
        try:
            self.assertNotIn("ROUTE_TARGET", checks(**bad))
        finally:
            del FILES[sql]

    def test_java_consts(self):
        self.case("JAVA_ID_CONST", "java/org/l2jmobius/gameserver/livingpop/Foo.java", "= 100;", "= 1234567;")  # 7 digits
        self.case("JAVA_ID_CONST", "java/org/l2jmobius/gameserver/livingpop/Foo.java", "int ESC_ID = 100;", "int[] ESC_ID = { 100, 999 };")


if __name__ == "__main__":
    unittest.main()
