"""Checks the mechanics of a short measuring-run probe, from the run's output and logs.
Usage: measure_probe_check.py RUN_OUTPUT.txt HOT.log COLD.log HOT.csv COLD.csv BOTS
Prints PROBE OK only if every check passes, else PROBE FAILED with each failure; PROBE INVALID when the run itself did not
produce what the checks read (no output lines, no logs, no CSV)."""
import csv
import os
import re
import sys

run_out_p, hot_log_p, cold_log_p, hot_csv_p, cold_csv_p, bots = sys.argv[1:7]
bots = int(bots)
missing = [p for p in (run_out_p, hot_log_p, cold_log_p, hot_csv_p, cold_csv_p) if not os.path.exists(p)]
if missing:
    print("PROBE INVALID: missing", missing)
    sys.exit(0)
run_out = open(run_out_p, errors="replace").read()
logs = {"hot": open(hot_log_p, errors="replace").read(), "cold": open(cold_log_p, errors="replace").read()}
fails, notes = [], []

# 1. Same start state, read before each boot: both halves boot at the same sim time, every bot's last resolve is that time,
#    and the state files in log are exactly the snapshot's.
checks = {m: (int(t), int(bad), int(n), int(saved), int(diff), int(extra)) for m, t, bad, n, saved, diff, extra in re.findall(
    r"MEASURE CHECK (\w+): boots at sim time (\d+) .*?bots whose last resolve is not the boot time: (\d+) of (\d+); state files: (\d+) saved, (\d+) not identical in log, (-?\d+) extra in log", run_out)}
if sorted(checks) != ["cold", "hot"]:
    print("PROBE INVALID: start-state lines missing, found", sorted(checks))
    sys.exit(0)
if checks["hot"][0] != checks["cold"][0]:
    fails.append(f"the halves boot at different sim times: {checks['hot'][0]} and {checks['cold'][0]}")
for m, (t, bad, n, saved, diff, extra) in checks.items():
    if bad != 0 or n == 0:
        fails.append(f"{m}: {bad} of {n} bots not at the boot time")
    if saved == 0 or diff != 0 or extra != 0:
        fails.append(f"{m}: state files saved {saved}, not identical {diff}, extra {extra}")

# 2. The same bots, starting the same way. Every hot pick has a cold baseline; each bot's seconds since its last resolve at the baseline
#    is under 5 minutes in both halves; (level, zone) match. The 60 s lead before the baseline is random in each half, so one bot may differ
#    by at most one level or its zone; more than that, or a bigger level jump, is what a catch-up or an unequal start looks like.
rows = {m: list(csv.DictReader(open(p))) for m, p in (("hot", hot_csv_p), ("cold", cold_csv_p))}
for m in rows:
    if len(rows[m]) != bots:
        fails.append(f"{m} CSV has {len(rows[m])} rows, not {bots}")
for m in logs:
    if f"MEASURE ROWS {m}: {bots} of {bots}" not in run_out:
        fails.append(f"no 'MEASURE ROWS {m}: {bots} of {bots}' line")
if f"measures the {bots} bots the hot half picked" not in logs["cold"]:
    fails.append(f"the cold half did not measure the {bots} bots the hot half picked")
base = {m: {n: (int(lvl), zone.strip(), int(ago)) for n, lvl, zone, ago in re.findall(r"MEASURE baseline (\S+) level (\d+) zone (.+?) activity .*?last resolved (-?\d+) s ago", logs[m])} for m in logs}
if len(base["hot"]) != bots:
    fails.append(f"{len(base['hot'])} hot baselines, not {bots}")
differ = []
for name, (lvl, zone, ago) in base["hot"].items():
    c = base["cold"].get(name)
    if c is None:
        fails.append(f"{name}: no cold baseline")
        continue
    for m, a in (("hot", ago), ("cold", c[2])):
        if not (0 <= a <= 300):
            fails.append(f"{name}: {m} baseline last resolved {a} s ago (over 5 minutes, or negative)")
    if (lvl, zone) != (c[0], c[1]):
        differ.append(name)
        if abs(lvl - c[0]) > 1:
            fails.append(f"{name}: level {lvl} hot, {c[0]} cold (more than one level apart)")
        notes.append(f"{name}: hot {lvl} {zone}, cold {c[0]} {c[1]}")
if len(differ) > 1:
    fails.append(f"{len(differ)} bots started differently (one is allowed for the random lead): {differ}")

# 3. Counting and live bodies: the new columns are there, every hot bot was live 80% of the half, each half counted zone hunting time.
for m in rows:
    for col in ("zone_hunt_hours", "zone_kills", "zone_formula_exp", "max_dry_minutes", "live_share"):
        if rows[m] and col not in rows[m][0]:
            fails.append(f"{m} CSV has no {col} column")
low = [r["name"] for r in rows["hot"] if float(r.get("live_share") or 0) < 0.8]
if low:
    fails.append(f"hot bots live under 80% of the half: {low}")
for m in rows:
    if not any(float(r.get("zone_hunt_hours") or 0) > 0 for r in rows[m]):
        fails.append(f"{m}: no bot counted any zone hunting time")
    # The counting must have counted: most bots killed something in their zone, priced above zero.
    killers = [r["name"] for r in rows[m] if float(r.get("zone_kills") or 0) > 0 and float(r.get("zone_formula_exp") or 0) > 0]
    if len(killers) < bots - 1:
        fails.append(f"{m}: only {len(killers)} of {bots} bots have zone kills priced above zero (the counting or the hunting does not work)")
# The live bodies fought: most hot bots spent some sampled time swinging or casting.
fighters = [r["name"] for r in rows["hot"] if float(r.get("fight_share") or 0) > 0]
if len(fighters) < bots - 1:
    fails.append(f"hot: only {len(fighters)} of {bots} live bodies were ever seen fighting")

for m in rows:
    hours = sum(float(r.get("zone_hunt_hours") or 0) for r in rows[m])
    kills = sum(float(r.get("zone_kills") or 0) for r in rows[m])
    print(f"{m}: {len(rows[m])} bots, {hours * 60:.0f} zone-hunting minutes, {kills:.0f} zone kills (reported only; too few to size or judge anything)")
for n in notes:
    print("note:", n)
for f in fails:
    print("PROBE CHECK FAILED:", f)
print("PROBE", "OK" if not fails else "FAILED")
