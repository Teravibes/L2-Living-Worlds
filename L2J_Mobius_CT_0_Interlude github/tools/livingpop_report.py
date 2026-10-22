"""Report on a Living Population run from its analysis export (AnalysisExport = True in the living-population module.ini).

Reads LivingPopulation-samples.csv, -decisions.jsonl and -fights.jsonl (plus their .1 copies) from the folder that holds
the snapshot file, and prints a Markdown report: leveling per class, where the time goes, deaths by zone, money by level,
live (hot) hunting against the cold model, fights of live bots (FightLog), bots that look stuck, and the most frequent
decisions. All times are sim time (UTC).

A fresh or reset population (or the GM command .livingpop newrun) moves the last run's files into
LivingPopulation-runs/<sim time>/; point the script at one of those folders to report on an older run.

    python livingpop_report.py <folder> [--out report.md] [--bot NAME] [--stuck-hours 3] [--max-level 80]

--bot NAME prints that bot's decisions and samples as a timeline instead.
"""
import argparse
import csv
import json
import re
import statistics
import sys
from collections import Counter, defaultdict
from pathlib import Path

HOUR = 3_600_000


def files(folder, name):
    """The .1 copy (older) first, then the current file."""
    return [p for p in (folder / (name + ".1"), folder / name) if p.exists()]


def load_samples(folder):
    rows = []
    for path in files(folder, "LivingPopulation-samples.csv"):
        with path.open(newline="", encoding="utf-8") as handle:
            for row in csv.DictReader(handle):
                try:
                    row["t"] = int(row["t"])
                    for key in ("id", "class", "level", "exp_into_level", "adena", "gear_tier", "soulshots", "escapes", "deaths", "adena_earned", "items_worth"):
                        row[key] = int(row[key] or 0)
                    row["exp_total"] = int(row["exp_total"]) if row.get("exp_total") else None
                    row["kills"] = float(row["kills"] or 0)
                except (KeyError, ValueError, TypeError):
                    continue  # a row cut off by a crash or rotation
                if not row.get("name"):
                    continue
                rows.append(row)
    rows.sort(key=lambda r: (r["t"], r["id"]))
    return rows


def load_decisions(folder, name="LivingPopulation-decisions.jsonl"):
    out = []
    for path in files(folder, name):
        with path.open(encoding="utf-8") as handle:
            for line in handle:
                try:
                    out.append(json.loads(line))
                except ValueError:
                    continue
    out.sort(key=lambda d: d.get("t", 0))
    return out


def pattern(text):
    """A decision's text with numbers blanked, so the same kind of decision groups together."""
    text = re.sub(r"\d[\d,.]*", "#", text or "")
    return text[:110]


def table(headers, rows):
    lines = ["| " + " | ".join(headers) + " |", "|" + "---|" * len(headers)]
    lines += ["| " + " | ".join(str(c) for c in row) + " |" for row in rows]
    return "\n".join(lines)


def by_bot(samples):
    bots = defaultdict(list)
    for row in samples:
        bots[row["id"]].append(row)
    return bots


def report(samples, decisions, stuck_hours, max_level, fights=()):
    out = []
    if not samples:
        return "No samples found. Is AnalysisExport = True, and has the server run for a sample interval?"
    start, end = samples[0]["t"], samples[-1]["t"]
    bots = by_bot(samples)
    out.append("# Living Population run report")
    out.append(f"Sim time {samples[0]['sim']} to {samples[-1]['sim']} ({(end - start) / HOUR:.1f} sim hours), {len(bots)} bots, {len(samples)} samples, {len(decisions)} decisions.")

    # Leveling per class: levels gained per sim hour, from each bot's first to last sample.
    per_class = defaultdict(list)
    final_levels = defaultdict(list)
    for rows in bots.values():
        first, last = rows[0], rows[-1]
        hours = (last["t"] - first["t"]) / HOUR
        cls = last.get("class_name") or str(last["class"])
        final_levels[cls].append(last["level"])
        if hours >= 1:
            per_class[cls].append((last["level"] - first["level"]) / hours)
    out.append("\n## Leveling by class (class at the last sample)")
    out.append(table(["class", "bots", "median level now", "max level", "median levels / sim hour"], [
        (cls, len(final_levels[cls]), statistics.median(final_levels[cls]), max(final_levels[cls]), f"{statistics.median(per_class[cls]):.2f}" if per_class[cls] else "-")
        for cls in sorted(final_levels)]))

    # Where the time goes: share of samples per activity.
    activities = Counter(row["activity"] for row in samples)
    total = sum(activities.values())
    out.append("\n## Where the time goes (share of samples)")
    out.append(table(["activity", "share"], [(act or "-", f"{100 * n / total:.1f}%") for act, n in activities.most_common()]))

    # Deaths by zone: the rise in a bot's death count between two samples, put on the zone of the later sample.
    deaths = Counter()
    zone_hours = Counter()
    for rows in bots.values():
        for prev, cur in zip(rows, rows[1:]):
            zone = cur["zone"] or "-"
            if cur["activity"] in ("", "hunting"):  # ColdLife.isHunting
                zone_hours[zone] += (cur["t"] - prev["t"]) / HOUR
            deaths[zone] += max(0, cur["deaths"] - prev["deaths"])
    out.append("\n## Deaths by zone")
    out.append(table(["zone", "deaths", "hunting bot-hours", "deaths / hunting hour"], [
        (zone, n, f"{zone_hours[zone]:.1f}", f"{n / zone_hours[zone]:.2f}" if zone_hours[zone] > 0 else "-")
        for zone, n in deaths.most_common(15) if n > 0]))

    # Money by level band, at the last sample of each bot, and adena earned per sim hour.
    bands = defaultdict(list)
    earn = defaultdict(list)
    for rows in bots.values():
        first, last = rows[0], rows[-1]
        band = (last["level"] // 10) * 10
        bands[band].append(last["adena"])
        hours = (last["t"] - first["t"]) / HOUR
        if hours >= 1:
            earn[band].append((last["adena_earned"] - first["adena_earned"]) / hours)
    out.append("\n## Money by level band (last sample)")
    out.append(table(["levels", "bots", "median adena", "median earned / sim hour"], [
        (f"{band}-{band + 9}", len(bands[band]), f"{int(statistics.median(bands[band])):,}", f"{int(statistics.median(earn[band])):,}" if earn[band] else "-")
        for band in sorted(bands)]))

    # Stuck: same activity and place, and no experience gained, for stuck_hours or more at the end of the run.
    stuck = []
    gaps = sorted(b["t"] - a["t"] for rows in bots.values() for a, b in zip(rows, rows[1:]))
    interval = gaps[len(gaps) // 2] if gaps else 0
    for rows in bots.values():
        last = rows[-1]
        if (last["t"] < end - 2 * interval) or (last["level"] >= max_level):
            continue  # removed during the run, or at the level cap where no experience is expected
        place = (last["activity"], last["zone"], last["town"], last["level"], last["exp_into_level"])
        since = last["t"]
        for row in reversed(rows):
            if (row["activity"], row["zone"], row["town"], row["level"], row["exp_into_level"]) != place:
                break
            since = row["t"]
        if (last["t"] - since) / HOUR >= stuck_hours:
            stuck.append((last["name"], last["level"], last["activity"], last["zone"] or last["town"] or "-", f"{(last['t'] - since) / HOUR:.1f}"))
    out.append(f"\n## Possibly stuck (no change for {stuck_hours}+ sim hours at the end)")
    out.append(table(["bot", "level", "activity", "where", "sim hours"], stuck) if stuck else "None.")

    # Live vs model: hunting spans of the same bot in the same zone, split by phase (hot = live play, cold = the model).
    gaps = sorted(b["t"] - a["t"] for rows in bots.values() for a, b in zip(rows, rows[1:]))
    interval = gaps[len(gaps) // 2] if gaps else 0
    spans = defaultdict(lambda: {"hours": 0.0, "exp": 0, "deaths": 0, "adena": 0})
    for rows in bots.values():
        for prev, cur in zip(rows, rows[1:]):
            if (prev["activity"], prev["zone"], prev["phase"]) != (cur["activity"], cur["zone"], cur["phase"]) or cur["activity"] not in ("", "hunting"):
                continue
            if cur["t"] - prev["t"] > 2 * interval or prev["exp_total"] is None or cur["exp_total"] is None:
                continue
            band = (cur["level"] // 5) * 5
            span = spans[(cur["zone"] or "-", band, cur["phase"] or "cold")]
            span["hours"] += (cur["t"] - prev["t"]) / HOUR
            span["exp"] += cur["exp_total"] - prev["exp_total"]
            span["deaths"] += max(0, cur["deaths"] - prev["deaths"])
            span["adena"] += cur["adena"] - prev["adena"]
    out.append("\n## Live vs model (hunting time, hot = live play, cold = the model)")
    rows_out = []
    for (zone, band, phase), hot in sorted(spans.items()):
        cold = spans.get((zone, band, "cold"))
        if phase != "hot" or hot["hours"] < 0.25 or not cold or cold["hours"] < 0.25:
            continue
        rate = lambda s, k: s[k] / s["hours"]
        ratio = (rate(hot, "exp") / rate(cold, "exp")) if rate(cold, "exp") > 0 else 0
        rows_out.append((zone, f"{band}-{band + 4}", f"{int(rate(cold, 'exp')):,}", f"{int(rate(hot, 'exp')):,}", f"{ratio:.2f}", f"{rate(cold, 'deaths'):.2f}", f"{rate(hot, 'deaths'):.2f}", f"{int(rate(cold, 'adena')):,}", f"{int(rate(hot, 'adena')):,}", f"{cold['hours']:.1f} / {hot['hours']:.1f}"))
    out.append(table(["zone", "levels", "cold exp/h", "hot exp/h", "hot/cold", "cold deaths/h", "hot deaths/h", "cold net adena/h", "hot net adena/h", "bot-hours cold / hot"], rows_out) if rows_out else
               "No zone and level band has both live and cold hunting time yet (at least 15 min each). Live time comes at speed 1 with a player near, or bots kept live with .livingpop hot.")

    # Fights of live bots (FightLog).
    if fights:
        by_class = defaultdict(list)
        skills_by_class = defaultdict(Counter)
        for f in fights:
            by_class[f.get("class_name") or "-"].append(f)
            for name, count in (f.get("skills") or {}).items():
                skills_by_class[f.get("class_name") or "-"][name] += count
        out.append("\n## Fights of live bots (FightLog)")
        out.append(table(["class", "fights", "median seconds", "median damage / s", "median damage taken", "median HP left", "top skills"], [
            (cls, len(fs), f"{statistics.median(f['seconds'] for f in fs):.1f}", f"{statistics.median(f['dealt'] / max(0.1, f['seconds']) for f in fs):.0f}", f"{statistics.median(f['taken'] for f in fs):.0f}", f"{statistics.median(f['hp_left'] for f in fs):.2f}", ", ".join(f"{n} x{c}" for n, c in skills_by_class[cls].most_common(4)) or "-")
            for cls, fs in sorted(by_class.items())]))
        by_zone = defaultdict(list)
        for f in fights:
            by_zone[f.get("zone") or "-"].append(f)
        out.append("\n## Fights by zone")
        out.append(table(["zone", "fights", "median seconds", "median monster level", "median bot level"], [
            (zone, len(fs), f"{statistics.median(f['seconds'] for f in fs):.1f}", statistics.median(f["npc_level"] for f in fs), statistics.median(f["level"] for f in fs))
            for zone, fs in sorted(by_zone.items(), key=lambda kv: -len(kv[1]))[:15]]))

    # Decisions: most frequent kinds, by situation key and by text pattern.
    if decisions:
        keys = Counter(d.get("key") for d in decisions if d.get("key"))
        texts = Counter(pattern(d.get("text")) for d in decisions)
        out.append("\n## Most frequent decisions (text, numbers blanked)")
        out.append(table(["count", "decision"], [(n, t.replace("|", "/")) for t, n in texts.most_common(25)]))
        if keys:
            out.append("\n## Recurring situations (by key)")
            out.append(table(["count", "key"], [(n, k) for k, n in keys.most_common(15)]))
    return "\n".join(out)


def timeline(samples, decisions, name, fights=()):
    wanted = name.lower()
    events = [(d["t"], d.get("sim", ""), "decision", f"L{d.get('level')} {d.get('activity')} @ {d.get('zone') or d.get('town')}: {d.get('text')}") for d in decisions if (d.get("name") or "").lower() == wanted]
    events += [(f["t"], f.get("sim", ""), "fight", f"L{f.get('level')} killed {f.get('npc_name')} (L{f.get('npc_level')}) in {f.get('seconds')}s, dealt {f.get('dealt')}, took {f.get('taken')}") for f in fights if (f.get("name") or "").lower() == wanted]
    events += [(r["t"], r["sim"], "sample", f"L{r['level']} {r['activity']} @ {r['zone'] or r['town']}, adena {r['adena']:,}, deaths {r['deaths']}") for r in samples if r["name"].lower() == wanted]
    if not events:
        return f"No data for a bot named {name}."
    events.sort()
    return "\n".join(f"{sim}  {kind:8}  {text}" for _, sim, kind, text in events)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", type=Path, help="the folder with LivingPopulation-samples.csv and -decisions.jsonl")
    parser.add_argument("--out", type=Path, help="write the report to this file instead of the screen")
    parser.add_argument("--bot", help="print one bot's timeline instead of the report")
    parser.add_argument("--stuck-hours", type=float, default=3.0, help="sim hours without change that count as stuck (default 3)")
    parser.add_argument("--max-level", type=int, default=80, help="the level cap; bots there are not counted as stuck (default 80)")
    args = parser.parse_args()
    samples, decisions = load_samples(args.folder), load_decisions(args.folder)
    fights = load_decisions(args.folder, "LivingPopulation-fights.jsonl")
    text = timeline(samples, decisions, args.bot, fights) if args.bot else report(samples, decisions, args.stuck_hours, args.max_level, fights)
    if args.out:
        args.out.write_text(text + "\n", encoding="utf-8")
        print(f"Wrote {args.out}")
    else:
        sys.stdout.reconfigure(encoding="utf-8")
        print(text)


if __name__ == "__main__":
    main()
