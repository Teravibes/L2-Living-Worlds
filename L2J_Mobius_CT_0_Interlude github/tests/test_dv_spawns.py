import atexit
import importlib.util
import shutil
import struct
import sys
import tempfile
import unittest
from pathlib import Path

GAME = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(GAME / "tools" / "data_validators"))
from index import Index  # noqa: E402

spec = importlib.util.spec_from_file_location("check_spawns", GAME / "tools" / "data_validators" / "check_spawns.py")
cs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cs)

NPCS = """<list>
<npc id="1" level="1" type="Monster" name="Mob"/>
<npc id="2" level="1" type="Merchant" name="Shop"/>
<npc id="3" level="1" type="RaidBoss" name="Raid"/>
<npc id="4" level="1" type="GrandBoss" name="Grand"/>
<npc id="5" level="1" type="Monster" name="Bird"><status flying="true"/></npc>
</list>"""
ITEMS = '<list><item id="57" type="EtcItem" name="Adena"/></list>'
PEACE = """<list enabled="true"><zone name="town" id="1" type="PeaceZone" shape="Cuboid" minZ="-100" maxZ="100">
<node X="0" Y="0"/><node X="100" Y="100"/></zone></list>"""
CLASSES = {"Monster": "Attackable", "RaidBoss": "Monster", "GrandBoss": "Monster", "Merchant": "Folk"}


def spawn_file(body):
    return '<list enabled="true"><spawn name="t">' + body + "</spawn></list>"


class Fake:
    def __init__(self, spawn="", tele="", raid="", grand="", zones=None):
        g = Path(tempfile.mkdtemp())
        atexit.register(shutil.rmtree, g, True)
        data = g / "dist" / "game" / "data"
        for sub, name, text in (("stats/npcs", "1.xml", NPCS), ("stats/items", "1.xml", ITEMS), ("spawns", "a.xml", spawn), ("teleporters", "9.xml", tele), ("zones", "peace.xml", PEACE)):
            (data / sub).mkdir(parents=True, exist_ok=True)
            if text:
                (data / sub / name).write_text(text)
        if zones:
            (data / "zones" / "extra.xml").write_text(zones)
        sql = g / "dist" / "db_installer" / "sql" / "game"
        sql.mkdir(parents=True)
        (sql / "raidboss_spawnlist.sql").write_text(raid)
        (sql / "grandboss_data.sql").write_text(grand)
        inst = g / "java" / "org" / "l2jmobius" / "gameserver" / "model" / "actor" / "instance"
        inst.mkdir(parents=True)
        for k, v in CLASSES.items():
            (inst / f"{k}.java").write_text(f"public class {k} extends {v} " + "{}")
        (g / "tools").mkdir()
        (g / "tools" / "build_living_zones.py").write_text((GAME / "tools" / "build_living_zones.py").read_text())
        self.ix = Index(g)

    def geo(self, height, blocks=None):
        """a flat region 16_24 (x -131072..-98304, y 196608..229376): every block flat at `height`, except `blocks` {(bx, by): height}."""
        d = self.ix.data / "geodata"
        d.mkdir(exist_ok=True)
        blocks = blocks or {}
        (d / "16_24.l2j").write_bytes(b"".join(b"\x00" + struct.pack("<h", blocks.get((i // 256, i % 256), height)) for i in range(65536)))
        return self

    def checks(self):
        return {(f["check"]) for f in cs.scan(self.ix)}

    def hits(self, name):
        return [f for f in cs.scan(self.ix) if f["check"] == name]


class SpawnChecks(unittest.TestCase):
    def test_npc_missing(self):
        self.assertIn("SPAWN_NPC_MISSING", Fake(spawn_file('<npc id="99" x="1" y="1" z="0"/>')).checks())
        self.assertNotIn("SPAWN_NPC_MISSING", Fake(spawn_file('<npc id="1" x="1" y="1" z="0"/>')).checks())

    def test_enabled_is_case_insensitive(self):
        self.assertIn("SPAWN_TYPE_SKIPPED", Fake(spawn_file('<npc id="3" x="1" y="1" z="0"/>').replace('enabled="true"', 'enabled="TRUE"')).checks())
        extra = PEACE.replace('name="town"', 'name="off"').replace('enabled="true"', 'enabled="FALSE"')
        self.assertEqual([z[0] for z in cs._load_zones(Fake(zones=extra).ix, {"PeaceZone"})], ["town"])

    def test_type_skipped(self):
        self.assertIn("SPAWN_TYPE_SKIPPED", Fake(spawn_file('<npc id="3" x="1" y="1" z="0"/>')).checks())
        self.assertNotIn("SPAWN_TYPE_SKIPPED", Fake(spawn_file('<npc id="4" x="1" y="1" z="0"/>')).checks())

    def test_no_location(self):
        self.assertIn("SPAWN_NO_LOCATION", Fake(spawn_file('<npc id="1"/>')).checks())
        ok = '<territory name="t" shape="Cuboid" minZ="0" maxZ="9"><node x="0" y="0"/><node x="5" y="5"/></territory><npc id="1"/>'
        late = '<npc id="1"/><territory name="t" shape="Cuboid" minZ="0" maxZ="9"><node x="0" y="0"/><node x="5" y="5"/></territory>'
        self.assertNotIn("SPAWN_NO_LOCATION", Fake('<list enabled="true"><spawn zone="t">' + ok + "</spawn></list>").checks())
        self.assertIn("SPAWN_NO_LOCATION", Fake('<list enabled="true"><spawn zone="t">' + late + "</spawn></list>").checks())

    def test_territory_invalid(self):
        bad = '<territory name="t" shape="NPoly" minZ="0" maxZ="9"><node x="0" y="0"/><node x="5" y="5"/></territory>'
        good = '<territory name="t" shape="NPoly" minZ="0" maxZ="9"><node x="0" y="0"/><node x="5" y="5"/><node x="0" y="5"/></territory>'
        self.assertIn("TERRITORY_INVALID", Fake('<list enabled="true"><spawn zone="t">' + bad + "</spawn></list>").checks())
        self.assertNotIn("TERRITORY_INVALID", Fake('<list enabled="true"><spawn zone="t">' + good + "</spawn></list>").checks())

    def test_duplicate(self):
        two = '<npc id="1" x="5000" y="5000" z="0"/><npc id="1" x="5004" y="5000" z="0"/>'
        far = '<npc id="1" x="5000" y="5000" z="0"/><npc id="1" x="5400" y="5000" z="0"/>'
        self.assertIn("SPAWN_DUPLICATE", Fake(spawn_file(two)).checks())
        self.assertNotIn("SPAWN_DUPLICATE", Fake(spawn_file(far)).checks())

    def test_in_peace(self):
        def fake(body, agro):
            f = Fake(spawn_file(body))
            f.ix.config.mkdir(parents=True, exist_ok=True)
            (f.ix.config / "NPC.ini").write_text(f"AltMobAgroInPeaceZone = {agro}\n")
            return f
        self.assertIn("SPAWN_IN_PEACE", fake('<npc id="1" x="50" y="50" z="0"/>', "False").checks())
        self.assertNotIn("SPAWN_IN_PEACE", fake('<npc id="1" x="50" y="50" z="0"/>', "True").checks())  # mobs may aggro in peace zones: no effect
        self.assertNotIn("SPAWN_IN_PEACE", fake('<npc id="2" x="50" y="50" z="0"/><npc id="1" x="500" y="50" z="0"/>', "False").checks())

    def test_no_floor(self):
        row = spawn_file('<npc id="2" x="-100000" y="200000" z="-3000"/>')
        self.assertIn("SPAWN_NO_FLOOR", Fake(row).geo(-1000).checks())
        self.assertNotIn("SPAWN_NO_FLOOR", Fake(row).geo(-3100).checks())
        self.assertNotIn("SPAWN_NO_FLOOR", Fake(spawn_file('<npc id="5" x="-100000" y="200000" z="-3000"/>')).geo(-1000).checks())  # flying

    def test_no_floor_water(self):
        # region-wide sea box reaching up under dry land
        sea = '<list enabled="true"><zone name="sea" id="9" type="WaterZone" shape="Cuboid" minZ="-5000" maxZ="-3200"><node X="-131000" Y="196700"/><node X="-98400" Y="229000"/></zone></list>'
        under = spawn_file('<npc id="1" x="-100000" y="200000" z="-3300"/>')
        self.assertIn("SPAWN_NO_FLOOR", Fake(under, zones=sea).geo(-1000).checks())  # inside the box, floor above its top: underground
        above = spawn_file('<npc id="1" x="-100000" y="200000" z="-3150"/>')
        self.assertNotIn("SPAWN_NO_FLOOR", Fake(above, zones=sea).geo(-3500).checks())  # floor 350 away but inside the water zone

    def test_no_floor_npc_reach(self):
        npc = spawn_file('<npc id="2" x="-100000" y="200000" z="-3000"/>')
        # the NPC's own block is a roof at -1000; the block 32 units east (bx 243, by 26) holds its floor
        self.assertNotIn("SPAWN_NO_FLOOR", Fake(npc).geo(-1000, {(243, 26): -3000}).checks())  # floor at its own height, 32 away
        self.assertIn("SPAWN_NO_FLOOR", Fake(npc).geo(-1000, {(243, 26): -3250}).checks())  # 3D distance sqrt(32^2+250^2) > 230
        self.assertIn("SPAWN_NO_FLOOR", Fake(npc).geo(-1000).checks())  # roof only

    def test_snap_squared(self):
        f = Fake(spawn_file('<npc id="1" x="-100000" y="200000" z="-3000"/>')).geo(-3100)
        java = f.ix.java / "org" / "l2jmobius" / "gameserver" / "model" / "spawns"
        java.mkdir(parents=True)
        (java / "Spawn.java").write_text("if (LocationUtil.calculateDistance(a, b, c, a, b, d, true, true) < 300) {}")
        self.assertIn("SPAWN_Z_SNAP_SQUARED", f.checks())
        (java / "Spawn.java").write_text("if (LocationUtil.calculateDistance(a, b, c, a, b, d, true, false) < 300) {}")
        self.assertNotIn("SPAWN_Z_SNAP_SQUARED", f.checks())


class BossChecks(unittest.TestCase):
    def test_bad_npc(self):
        self.assertIn("BOSS_TABLE_BAD_NPC", Fake(raid="(1,0,0,0,0),\n").checks())  # a Monster in the raid table
        self.assertIn("BOSS_TABLE_BAD_NPC", Fake(grand="(99,0,0,0,0),\n").checks())
        self.assertNotIn("BOSS_TABLE_BAD_NPC", Fake(raid="(3,0,0,0,0),\n", grand="(4,0,0,0,0),\n").checks())

    def test_duplicate_row(self):
        self.assertIn("BOSS_TABLE_DUPLICATE", Fake(raid="(3,0,0,0,0),\n(3,5,5,5,0),\n").checks())
        self.assertNotIn("BOSS_TABLE_DUPLICATE", Fake(raid="-- (3,0,0,0,0),\n(3,5,5,5,0),\n").checks())

    def test_double_spawn(self):
        self.assertIn("BOSS_DOUBLE_SPAWN", Fake(spawn_file('<npc id="4" x="900" y="900" z="0"/>'), grand="(4,0,0,0,0),\n").checks())
        self.assertNotIn("BOSS_DOUBLE_SPAWN", Fake(spawn_file('<npc id="3" x="900" y="900" z="0"/>'), raid="(3,0,0,0,0),\n").checks())  # XML skips RaidBoss


def tele(*locations, npc=2, listname="NORMAL"):
    return f'<list><npc id="{npc}"><teleport type="{listname}">' + "".join(locations) + "</teleport></npc></list>"


class TeleportChecks(unittest.TestCase):
    def test_fee_item(self):
        self.assertIn("TELEPORT_FEE_ITEM_MISSING", Fake(tele='<list><npc id="2"><teleport type="NORMAL"><location name="a" x="1" y="1" z="1" feeId="99" feeCount="5"/></teleport></npc></list>').checks())
        self.assertNotIn("TELEPORT_FEE_ITEM_MISSING", Fake(tele=tele('<location name="a" x="1" y="1" z="1" feeCount="5"/>')).checks())

    def test_npc_missing(self):
        self.assertIn("TELEPORT_NPC_MISSING", Fake(tele=tele('<location name="a" x="1" y="1" z="1"/>', npc=99)).checks())
        self.assertNotIn("TELEPORT_NPC_MISSING", Fake(tele=tele('<location name="a" x="1" y="1" z="1"/>')).checks())

    def test_list_overridden(self):
        f = Fake(tele=tele('<location name="a" x="1" y="1" z="1"/>'))
        (f.ix.data / "teleporters" / "10.xml").write_text(tele('<location name="b" x="2" y="2" z="2"/>'))
        self.assertIn("TELEPORT_LIST_OVERRIDDEN", f.checks())
        self.assertNotIn("TELEPORT_LIST_OVERRIDDEN", Fake(tele=tele('<location name="a" x="1" y="1" z="1"/>')).checks())

    def test_same_coords(self):
        self.assertIn("TELEPORT_SAME_COORDS_NAMES", Fake(tele=tele('<location name="a" x="1" y="1" z="1"/>', '<location name="b" x="1" y="1" z="1"/>')).checks())
        self.assertNotIn("TELEPORT_SAME_COORDS_NAMES", Fake(tele=tele('<location name="a" x="1" y="1" z="1"/>', '<location name="a" x="1" y="1" z="1"/>')).checks())

    def test_no_floor(self):
        loc = tele('<location name="a" x="-100000" y="200000" z="-3000"/>')
        self.assertIn("TELEPORT_NO_FLOOR", Fake(tele=loc).geo(-1000).checks())
        self.assertNotIn("TELEPORT_NO_FLOOR", Fake(tele=loc).geo(-3100).checks())


if __name__ == "__main__":
    unittest.main()
