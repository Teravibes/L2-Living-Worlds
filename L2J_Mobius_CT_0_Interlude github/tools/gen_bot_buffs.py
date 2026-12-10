#!/usr/bin/env python3
"""Writes the default dist/game/modules/living-population/config/bot_buffs.txt (the FreeBuffSuite templates).

Run from the game folder:  python3 tools/gen_bot_buffs.py
Each class gets the owner's Preset Buffer set (mystic classes the MAGE_ presets, the others FIGHTER_), plus the buffs of today's
phantom pre-buff kit (PhantomBuffs PREBUFF_*) whose abnormal type the preset does not already cover. A tank keeps no Berserker Spirit
(applyFullBuffs withholds it from tanks). Normal rows are cut to the stock caps (20 buffs, 12 songs/dances), the extras first.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "dist/game/modules/living-population/config/bot_buffs.txt"
MAX_BUFFS, MAX_DANCES = 20, 12  # Player.ini MaxBuffAmount / MaxDanceAmount (stock)

PRESETS = {  # the owner's Preset Buffer module (preset-buffer/scripts/PresetBufferNpc.java), {skillId: level}
    ("F", "Normal"): "4702:13,1068:3,1388:3,1040:3,1036:2,1045:6,1086:2,1204:2,1077:3,1242:3,1240:3,1268:4,1363:1,4700:13,1397:3,1259:4,1354:1,1062:2,1087:3,1048:6,271:1,275:1,274:1,264:1,267:1,269:1,304:1,364:1,349:1,268:1,265:1,310:1",
    ("M", "Normal"): "1353:1,1393:3,1392:3,1059:3,1085:3,1078:6,1303:2,1413:1,4703:13,1045:6,1048:6,1036:2,1040:3,1035:4,1204:2,1397:3,1062:2,1259:4,1354:1,1389:3,273:1,276:1,365:1,264:1,267:1,304:1,363:1,349:1,268:1,265:1,266:1,270:1",
    ("F", "Extended"): "1068:3,1388:3,1040:3,1036:2,1035:4,1045:6,1048:6,1086:2,1204:2,1077:3,1242:3,1240:3,1268:4,1363:1,4700:13,4702:13,1397:3,1062:2,1087:3,1043:1,1044:3,1259:4,1393:3,1392:3,1033:3,1182:3,1189:3,1191:3,1352:1,1353:1,1354:1,1032:3,271:1,272:1,274:1,275:1,277:1,307:1,309:1,310:1,311:1,264:1,265:1,266:1,267:1,268:1,269:1,270:1,304:1,305:1,306:1,308:1,349:1,363:1,364:1",
    ("M", "Extended"): "1059:3,1085:3,1078:6,1303:2,1413:1,4703:13,1045:6,1048:6,1036:2,1040:3,1035:4,1204:2,1397:3,1062:2,1087:3,1044:3,1389:3,1259:4,1393:3,1392:3,1033:3,1182:3,1189:3,1191:3,1352:1,1353:1,1354:1,1032:3,273:1,276:1,365:1,307:1,309:1,311:1,264:1,265:1,266:1,267:1,268:1,270:1,304:1,306:1,308:1,349:1,363:1",
}
BERSERKER = {1062, 4352, 4397}
TANK_NAMES = ("paladin", "dark_avenger", "darkavenger", "temple_knight", "templeknight", "shillien_knight", "shillienknight", "hell_knight", "hellknight", "phoenix_knight", "phoenixknight", "evas_templar", "eva_templar", "shillien_templar", "knight")


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def kit_arrays():
    text = read("java/org/l2jmobius/gameserver/managers/PhantomBuffs.java")
    out = {}
    for name in ("PREBUFF_COMMON", "PREBUFF_MELEE", "PREBUFF_CASTER", "PREBUFF_BERSERKER"):
        body = re.search(r"int\[\] " + name + r"\s*=\s*\{(.*?)\};", text, re.S).group(1)
        out[name] = [int(n) for n in re.findall(r"^\s*(\d+)", body, re.M)]
    return out


def classes():
    text = read("java/org/l2jmobius/gameserver/model/actor/enums/player/PlayerClass.java")
    return [(int(m.group(2)), m.group(1).lower(), m.group(3) == "true") for m in re.finditer(r"^\t([A-Z_]+)\((\d+), (true|false),", text, re.M)]


def skill_info():
    info = {}
    for xml in (ROOT / "dist/game/data/stats/skills").glob("*.xml"):
        text = xml.read_text(encoding="utf-8")
        for m in re.finditer(r'<skill id="(\d+)" levels="(\d+)"[^>]*>(.*?)</skill>', text, re.S):
            body = m.group(3)
            abn = re.search(r"<abnormalType>(\w+)</abnormalType>", body)
            dance = re.search(r"<isMagic>3</isMagic>", body) is not None
            info[int(m.group(1))] = (int(m.group(2)), abn.group(1) if abn else None, dance)
    return info


def parse(row):
    return [(int(a), int(b)) for a, b in (p.split(":") for p in row.split(","))]


def cut(row, info):
    buffs = dances = 0
    kept = []
    for sid, lvl in row:
        if info[sid][2]:
            dances += 1
            if dances > MAX_DANCES:
                continue
        else:
            buffs += 1
            if buffs > MAX_BUFFS:
                continue
        kept.append((sid, lvl))
    return kept


def main():
    kit, info = kit_arrays(), skill_info()
    lines = [
        "# Bot buff templates for FreeBuffSuite (module.ini). One row per class and set:",
        "#   <classId>|<Normal|Extended>|<skillId>:<level>,<skillId>:<level>,...",
        "# The set a bot uses is FreeBuffSuiteSet. A class with no row, or a missing file, gets the phantoms' pre-buff kit as before.",
        "# Normal rows fit the stock caps (Player.ini MaxBuffAmount 20 buffs, MaxDanceAmount 12 songs/dances); a longer Normal row is cut at load.",
        "# Rows are the Preset Buffer module's sets plus the pre-buff kit buffs the preset lacks (tools/gen_bot_buffs.py writes this file; your edits are yours).",
    ]
    widest = {"Extended": [0, 0]}
    for cid, name, mage in classes():
        tank = (not mage) and any(t in name for t in TANK_NAMES)
        for setname in ("Normal", "Extended"):
            row = parse(PRESETS[("M" if mage else "F", setname)])
            if tank:
                row = [(s, l) for s, l in row if s not in BERSERKER]
            have = {info[s][1] for s, _ in row} | {s for s, _ in row}
            wanted = list(kit["PREBUFF_COMMON"]) + (kit["PREBUFF_CASTER"] if mage else kit["PREBUFF_MELEE"] + ([] if tank else kit["PREBUFF_BERSERKER"]))
            for sid in wanted:
                if sid not in info:
                    sys.exit(f"skill {sid} of the kit is not in the skill data")
                if sid not in have and info[sid][1] not in have:
                    row.append((sid, info[sid][0]))
                    have.add(sid)
                    have.add(info[sid][1])
            if setname == "Normal":
                row = cut(row, info)
            else:
                widest["Extended"][0] = max(widest["Extended"][0], sum(1 for s, _ in row if not info[s][2]))
                widest["Extended"][1] = max(widest["Extended"][1], sum(1 for s, _ in row if info[s][2]))
            lines.append(f"{cid}|{setname}|" + ",".join(f"{s}:{l}" for s, l in row))
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"wrote {OUT} ({len(lines) - 5} rows); widest Extended row: {widest['Extended'][0]} buffs, {widest['Extended'][1]} songs/dances")


main()
