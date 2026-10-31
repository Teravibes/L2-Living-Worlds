"""Compares the hot and cold halves of the measuring run (the rule is in the run script's header).
Usage: measure_compare.py HOT.csv COLD.csv MINUTES"""
import csv
import random
import sys


def load(p):
    return {r["name"]: r for r in csv.DictReader(open(p))}


hot, cold = load(sys.argv[1]), load(sys.argv[2])
run_h = float(sys.argv[3]) / 60.0
f = lambda r, k: float(r.get(k) or 0)

compared, left_out, engine_out = [], [], 0
for name in sorted(hot):
    h = hot[name]
    c = cold.get(name)
    if c is None:
        left_out.append((name, "not in the cold half"))
        continue
    if (h["zone"] != c["zone"]) or (h["level_start"] != c["level_start"]):
        left_out.append((name, f'started differently: {h["zone"]} level {h["level_start"]} hot, {c["zone"]} level {c["level_start"]} cold'))
        continue
    if f(h, "live_share") < 0.8:
        left_out.append((name, f'live only {f(h, "live_share") * 100:.0f}% of the hot half (hot engine)'))
        engine_out += 1
        continue
    if f(h, "max_dry_minutes") >= 10:
        left_out.append((name, f'hot half went {f(h, "max_dry_minutes"):.0f} min hunting its zone without a kill (stuck: hot engine)'))
        engine_out += 1
        continue
    if f(h, "zone_hunt_hours") < 0.5 * run_h or f(c, "zone_hunt_hours") < 0.5 * run_h:
        left_out.append((name, f'hunted its zone {f(h, "zone_hunt_hours") * 60:.0f} min hot, {f(c, "zone_hunt_hours") * 60:.0f} min cold (under half the run)'))
        continue
    compared.append(name)

print(f'{"bot":<16}{"lvl":>4} {"zone":<24}{"kills/zh hot":>13}{"cold":>7}{"fexp/zh hot":>13}{"cold":>9}{"dry min hot":>12}{"cold":>6}{"deaths hot":>11}{"cold":>6}{"raw exp/h hot":>14}{"cold":>9}')
for name in compared:
    h, c = hot[name], cold[name]
    print(f'{name:<16}{int(h["level_start"]):>4} {h["zone"][:23]:<24}{f(h, "zone_kills") / f(h, "zone_hunt_hours"):>13.0f}{f(c, "zone_kills") / f(c, "zone_hunt_hours"):>7.0f}{f(h, "zone_formula_exp") / f(h, "zone_hunt_hours"):>13.0f}{f(c, "zone_formula_exp") / f(c, "zone_hunt_hours"):>9.0f}{f(h, "max_dry_minutes"):>12.1f}{f(c, "max_dry_minutes"):>6.1f}{int(f(h, "deaths")):>11}{int(f(c, "deaths")):>6}{f(h, "exp_per_hour"):>14.0f}{f(c, "exp_per_hour"):>9.0f}')
print()
for name, why in left_out:
    print(f"left out: {name}: {why}")
print()


def ratio(names, key):
    """cold over hot, each pooled as its zone kills (or formula exp) over its zone hunting hours"""
    hk = sum(f(hot[n], key) for n in names)
    ck = sum(f(cold[n], key) for n in names)
    hh = sum(f(hot[n], "zone_hunt_hours") for n in names)
    ch = sum(f(cold[n], "zone_hunt_hours") for n in names)
    return ((ck / ch) / (hk / hh)) if (hk > 0 and hh > 0 and ch > 0) else float("nan")


def spread(names, key):
    """90% interval of the cold/hot ratio over the bots, by resampling the bots (2,000 draws, fixed seed): bot kills vary more than a Poisson count"""
    rng = random.Random(7)
    draws = sorted(ratio([rng.choice(names) for _ in names], key) for _ in range(2000))
    draws = [d for d in draws if d == d]
    return (draws[int(0.05 * len(draws))], draws[int(0.95 * len(draws)) - 1]) if draws else (float("nan"), float("nan"))


def verdict(names, label, min_bots, min_kills):
    kills = (sum(f(hot[n], "zone_kills") for n in names), sum(f(cold[n], "zone_kills") for n in names))
    rk, rx = ratio(names, "zone_kills"), ratio(names, "zone_formula_exp")
    lo_k, hi_k = spread(names, "zone_kills") if names else (float("nan"),) * 2
    lo_x, hi_x = spread(names, "zone_formula_exp") if names else (float("nan"),) * 2
    hd = sum(f(hot[n], "deaths") for n in names) / run_h
    cd = sum(f(cold[n], "deaths") for n in names) / run_h
    judged = (len(names) >= min_bots) and (kills[0] >= min_kills) and ((hi_k - lo_k) <= 0.20) and ((hi_x - lo_x) <= 0.20)
    good = judged and (abs(rk - 1) <= 0.10) and (abs(rx - 1) <= 0.10)
    why = "" if judged else f' (not judged: needs {min_bots}+ bots, {min_kills}+ hot kills and a 90% interval no wider than 20 points)'
    print(f'{label}: {len(names)} bots, zone kills hot {kills[0]:.0f} cold {kills[1]:.0f}; kills/zone h cold/hot {rk:.3f} [90% {lo_k:.3f}-{hi_k:.3f}], formula exp/zone h cold/hot {rx:.3f} [90% {lo_x:.3f}-{hi_x:.3f}]; deaths/h hot {hd:.2f} cold {cd:.2f} (shown, not judged) {("PASS" if good else "FAIL") if judged else ""}{why}')
    return judged, good


bands = {}
for name in compared:
    bands.setdefault(int(hot[name]["level_start"]) // 10, []).append(name)
failed, passed = False, False
for band in sorted(bands):
    j, g = verdict(bands[band], f"levels {band * 10}-{band * 10 + 9}", 3, 300)
    failed |= j and not g
pj, pg = verdict(compared, "all compared bots pooled", 3, 900)
failed |= pj and not pg
picked = len(hot)
invalid = picked and (engine_out * 3 > picked)
print(f"compared {len(compared)} of {picked} picked, left out {len(left_out)} ({engine_out} for hot engine reasons)")
if invalid:
    print("MEASURE INVALID (over a third of the picked bots broke in the hot half: the hot engine, not the model, is what this run measured)")
elif failed:
    print("MEASURE FAIL")
elif pj:
    print("MEASURE PASS")
else:
    print("MEASURE NOT JUDGED (too few bots, kills, or too wide an interval)")
