"""Gate 0 data count (read-only): which living-population zones have which step 1b features.
Usage: python3 -I gate0_count.py <game dir>   (the dist/game folder)
"""
import glob, os, sys, xml.etree.ElementTree as ET
from collections import defaultdict

game = sys.argv[1]

# Skills: classify by effect names / abnormal types.
HEAL = {"Heal", "HealPercent", "HealOverTime"}
DOT = {"DamOverTime", "DamOverTimePercent"}
DISABLE_EFFECTS = {"BlockActions", "Sleep", "Root", "Paralyze", "Fear", "Mute", "Stun"}
DISABLE_ABN = {"STUN", "SLEEP", "ROOT", "PARALYZE", "FEAR", "SILENCE", "HOLD", "TURN_STONE"}
skills = {}
for f in glob.glob(os.path.join(game, "data/stats/skills/*.xml")):
    for s in ET.parse(f).getroot().iter("skill"):
        effs = {e.get("name") for e in s.iter("effect")}
        abn = (s.findtext("abnormalType") or "").strip()
        tags = set()
        if effs & HEAL:
            tags.add("heal")
        if effs & DOT:
            tags.add("dot")
        if (effs & DISABLE_EFFECTS) or abn in DISABLE_ABN:
            tags.add("disable")
        skills[int(s.get("id"))] = tags

npcs = {}
for f in glob.glob(os.path.join(game, "data/stats/npcs/*.xml")):
    for n in ET.parse(f).getroot().iter("npc"):
        ai = n.find("ai")
        atk = n.find("stats/attack")
        tags = set()
        if n.find("minions") is not None or n.find(".//minions") is not None:
            tags.add("minions")
        if ai is not None and ai.find("clanList") is not None and ai.find("clanList/clan") is not None:
            tags.add("clan")
        if ai is not None and ai.get("isAggressive", "true" if int(ai.get("aggroRange", "0") or 0) > 0 else "false") == "true" and int(ai.get("aggroRange", "0") or 0) > 0:
            tags.add("aggressive")
        if (ai is not None and ai.get("type") in ("ARCHER", "MAGE")) or (atk is not None and atk.get("type") == "BOW"):
            tags.add("ranged")
        for sk in n.findall("skillList/skill"):
            tags |= skills.get(int(sk.get("id")), set())
        npcs[int(n.get("id"))] = tags

FEATURES = ["aggressive", "minions", "clan", "heal", "disable", "ranged", "dot"]
root = ET.parse(os.path.join(game, "modules/living-population/data/zones.xml")).getroot()
zones = list(root.iter("zone"))
have = defaultdict(int)
rows = []
for z in zones:
    total = 0
    feat = defaultdict(int)
    for m in z.iter("monster"):
        c = int(m.get("count", "1"))
        total += c
        for t in npcs.get(int(m.get("npcId")), ()):
            feat[t] += c
    for k in FEATURES:
        if feat[k]:
            have[k] += 1
    rows.append((z.get("name"), z.get("minLevel"), z.get("maxLevel"), len(list(z.iter("spot"))), total, {k: feat[k] for k in FEATURES}))

print(f"zones: {len(zones)}  spots: {sum(r[3] for r in rows)}  monster spawns: {sum(r[4] for r in rows)}")
print("zones with each feature (any spawn): " + ", ".join(f"{k} {have[k]}" for k in FEATURES))
print("share of all spawns: " + ", ".join(f"{k} {sum(r[5][k] for r in rows) * 100 // max(1, sum(r[4] for r in rows))}%" for k in FEATURES))
print()
print("zone | lvl | spots | spawns | " + " | ".join(FEATURES) + "  (share of the zone's spawns, %)")
for name, lo, hi, spots, total, f in rows:
    print(f"{name} | {lo}-{hi} | {spots} | {total} | " + " | ".join(str(f[k] * 100 // max(1, total)) for k in FEATURES))
