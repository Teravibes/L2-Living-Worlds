"""Writes zone_combat.tsv for the Living Population cold-state model: the hunting-area monster averages (zone_monsters.csv) and the
gear curves (curves_points.csv) in one small file the module reads at start. Run build_zone_monsters.py, build_curves.py, build_buff_factors.py, build_rotation_table.py and build_sp_priority_rows.py first.
Usage: python3 build_zone_combat.py [out.tsv]
       python3 build_zone_combat.py --update-zones data/zone_combat.tsv   (keeps every other row, drops the ZONE/ZUNDEAD rows of zones that are no longer in
       zone_monsters.csv, and adds rows for the zones the file lacks. Rows of zones the file already has are left alone: the sim rows were run on them.)"""
import csv, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
UPDATE = len(sys.argv) > 2 and sys.argv[1] == "--update-zones"
out = sys.argv[2] if UPDATE else (sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "zone_combat.tsv"))
curves = {r["curve"]: r for r in csv.DictReader(open(os.path.join(HERE, "curves_points.csv"), encoding="utf-8"))}
GR = ["L1", "L20", "L40", "L52", "L61", "L76"]            # NG D C B A S
def row(name):
    r = curves[name]
    return [float(r[g]) if r[g] not in ("", None) else None for g in GR]
def fill(vals, fallback):
    return [v if v is not None else fb for v, fb in zip(vals, fallback)]
CURVES = [
    ("patk_melee", fill(row("P.Atk SWORD 2H"), row("P.Atk SWORD 1H"))),
    ("patk_bow", row("P.Atk BOW 2H")),
    ("matk_mage", fill(row("M.Atk magic BLUNT 2H"), row("M.Atk magic BLUNT 1H"))),
    ("pdef_tank", row("P.Def heavy +shield")), ("pdef_melee", row("P.Def heavy")), ("pdef_light", row("P.Def light")), ("pdef_robe", row("P.Def robe")),
    ("mdef_heavy", row("M.Def heavy")), ("mdef_light", row("M.Def light")), ("mdef_robe", row("M.Def robe")),
]
seen = set()


def zone_line(r):
    return "ZONE\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n" % (r["zone"], r["min_level"], r["max_level"], r["mob_level_avg"], r["hp"], r["p_def"], r["m_def"], r["p_atk"], r["m_atk"], r["respawn_per_min"], r["spots"], r["aggressive_pct"], r["exp"], r["accuracy"], r["atk_speed"], r["crit"], r["shot_prob"])


if UPDATE:
    rows = [r for r in csv.DictReader(open(os.path.join(HERE, "zone_monsters.csv"), encoding="utf-8")) if r["hp"]]
    wanted = {r["zone"]: r for r in rows}
    lines, have, last_zone, last_undead = [], set(), -1, -1
    for line in open(out, encoding="utf-8", newline="").read().splitlines(keepends=True):
        kind, _, rest = line.partition("\t")
        zone = rest.split("\t")[0] if kind in ("ZONE", "ZUNDEAD") else None
        if zone is not None and zone not in wanted:
            continue  # a ground that is now split into parts, or a zone that left the catalog
        lines.append(line)
        if kind == "ZONE":
            have.add(zone)
            last_zone = len(lines)
        elif kind == "ZUNDEAD":
            last_undead = len(lines)
    new = [r for r in rows if r["zone"] not in have]
    lines[last_zone:last_zone] = [zone_line(r) for r in new]
    undead_at = last_undead + len(new) if last_undead >= 0 else -1
    have_undead = {l.split("\t")[1] for l in lines if l.startswith("ZUNDEAD\t")}
    extra = ["ZUNDEAD\t%s\t%.3f\n" % (r["zone"], float(r["undead_pct"]) / 100.0) for r in new if r.get("undead_pct") and float(r["undead_pct"]) > 0 and r["zone"] not in have_undead]
    if undead_at >= 0:
        lines[undead_at:undead_at] = extra
    open(out, "w", encoding="utf-8", newline="").write("".join(lines))
    print("updated", out, "-", len(new), "zones added,", len(have), "kept")
    sys.exit(0)
with open(out, "w", encoding="utf-8", newline="") as f:
    f.write("#CURVE\tname\tNG\tD\tC\tB\tA\tS   (+0 gear, best of each grade; see tools/combat_sim/curves.md)\n")
    f.write("#ZONE\tname\tminLevel\tmaxLevel\tmobLevelAvg\thp\tpDef\tmDef\tpAtk\tmAtk\trespawnPerMin\tspots\taggressivePct\texpPerKill\taccuracy\tatkSpeed\tcritPercent\tshotShare   (spawn-weighted averages; see zone_monsters.md)\n")
    for n, v in CURVES:
        f.write("CURVE\t%s\t%s\n" % (n, "\t".join("%g" % x for x in v)))
    for r in csv.DictReader(open(os.path.join(HERE, "zone_monsters.csv"), encoding="utf-8")):
        if r["zone"] in seen or not r["hp"]:
            continue
        seen.add(r["zone"])
        f.write(zone_line(r))
    f.write("#ZUNDEAD\tzone\tshare   (share of the zone's monsters that are undead: healers and Phoenix Knight use their undead rotation for that share)\n")
    for r in csv.DictReader(open(os.path.join(HERE, "zone_monsters.csv"), encoding="utf-8")):
        if r.get("undead_pct") and float(r["undead_pct"]) > 0 and r["zone"] in seen:
            f.write("ZUNDEAD\t%s\t%.3f\n" % (r["zone"], float(r["undead_pct"]) / 100.0))
    bf = os.path.join(HERE, "buff_factors.tsv")
    if os.path.exists(bf):                                  # full-buffer-party multipliers by role and level (buffed leveling option)
        f.write("#BUFF\trole\tlevel\tdamageMult\tpDefMult\tmDefMult   (full buffer party; see tools/combat_sim/build_buff_factors.py)\n")
        for line in open(bf, encoding="utf-8"):
            if line.startswith("BUFF"):
                f.write(line)
    for extra in ("rest_rows.tsv",):                        # rest estimate per zone, role and level (kills factor from sitting)
        ep = os.path.join(HERE, extra)
        if os.path.exists(ep):
            f.write(open(ep, encoding="utf-8").read())
    nb = os.path.join(HERE, "newbie_buff_rows.tsv")
    if os.path.exists(nb):                                  # Newbie Helper buffs, levels 8-25
        f.write(open(nb, encoding="utf-8").read())
    bb = os.path.join(HERE, "buffer_extra_rows.tsv")
    if os.path.exists(bb):                                  # Hierophant / Doom Cryer run speed, HP regen, absorb, HP for solo bots from level 26
        f.write(open(bb, encoding="utf-8").read())
    pb = os.path.join(HERE, "party_buff_rows.tsv")
    if os.path.exists(pb):                                  # one buffer line's multipliers per role and level (cold party model)
        f.write(open(pb, encoding="utf-8").read())
    rr = os.path.join(HERE, "rotation_rows.tsv")
    if os.path.exists(rr):                                  # sim best rotations per line and level (real time-to-kill option)
        f.write(open(rr, encoding="utf-8").read())
    sr = os.path.join(HERE, "sp_priority_rows.tsv")
    if os.path.exists(sr):                                  # the order bots learn skills in (tier A saves SP)
        f.write(open(sr, encoding="utf-8").read())
    hr = os.path.join(HERE, "heal_rows.tsv")
    if os.path.exists(hr):                                  # the heals each line can cast on itself, and Servitor Heal (self heals)
        f.write(open(hr, encoding="utf-8").read())
print(len(seen), "zones,", len(CURVES), "curves ->", out)
