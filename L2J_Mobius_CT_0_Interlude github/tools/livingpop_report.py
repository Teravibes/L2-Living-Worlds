"""Report on a Living Population run from its analysis export (AnalysisExport = True in the living-population module.ini).

Reads LivingPopulation-samples.csv, -decisions.jsonl and -fights.jsonl (plus their .1 copies) from the folder that holds
the snapshot file, and prints a Markdown report: leveling per class, where the time goes, deaths by zone, money by level,
live (hot) hunting against the cold model, fights of live bots (FightLog), bots that look stuck, and the most frequent
decisions, and clan members against clanless bots of the same class, level band and activity. All times are sim time (UTC).

A fresh or reset population (or the GM command .livingpop newrun) moves the last run's files into
LivingPopulation-runs/<sim time>/; point the script at one of those folders to report on an older run.

    python livingpop_report.py <folder> [--out report.md] [--html report.html] [--bot NAME] [--stuck-hours 3] [--max-level 80]

--html writes the same report as one page with charts (level over time by class, adena over time, where the time goes,
deaths by zone) that opens offline in any browser.

--bot NAME prints that bot's decisions and samples as a timeline instead.
"""
import argparse
import html
import csv
import json
import re
import statistics
import sys
from collections import Counter, defaultdict
from pathlib import Path

HOUR = 3_600_000


def files(folder, name):
    """The numbered copies (.1 is the oldest; a fast run keeps every full file as the next number), then the current file."""
    copies = sorted((p for p in folder.glob(name + ".*") if p.suffix[1:].isdigit()), key=lambda p: int(p.suffix[1:]))
    return copies + [p for p in (folder / name,) if p.exists()]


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
                    row["clan_id"] = int(row["clan_id"]) if row.get("clan_id") else None  # None: a file from before the column
                except (KeyError, ValueError, TypeError):
                    continue  # a row cut off by a crash or rotation
                if not row.get("name"):
                    continue
                rows.append(row)
    rows.sort(key=lambda r: (r["t"], r["id"]))
    return rows


def live_model_spans(rows, interval):
    """The (prev, cur) sample pairs of one bot that count for the live-vs-model rates: both hunting in the same zone and phase, or
    hunting then dead (a bot that dies stops hunting, so without the second kind no death would ever fall inside a hunting span; its
    death counts toward the span it ends). At most two sample intervals apart, experience known at both ends."""
    for prev, cur in zip(rows, rows[1:]):
        if prev["activity"] not in ("", "hunting"):
            continue
        if cur["activity"] != "dead" and ((prev["activity"], prev["zone"], prev.get("phase")) != (cur["activity"], cur["zone"], cur.get("phase")) or cur["activity"] not in ("", "hunting")):
            continue
        if cur["activity"] == "dead" and prev.get("phase") != cur.get("phase"):
            continue
        if cur["t"] - prev["t"] > 2 * interval or prev["exp_total"] is None or cur["exp_total"] is None:
            continue
        yield prev, cur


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
        for prev, cur in live_model_spans(rows, interval):
            ended_dead = cur["activity"] == "dead"
            at = prev if ended_dead else cur  # a span that ends in death belongs to the zone it was hunting in
            band = (at["level"] // 5) * 5
            span = spans[(at["zone"] or "-", band, at.get("phase") or "cold")]
            span["hours"] += (cur["t"] - prev["t"]) / HOUR
            span["exp"] += max(0, cur["exp_total"] - prev["exp_total"]) if ended_dead else cur["exp_total"] - prev["exp_total"]
            span["deaths"] += max(0, cur["deaths"] - prev["deaths"])
            span["adena"] += max(0, cur["adena"] - prev["adena"]) if ended_dead else cur["adena"] - prev["adena"]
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

    out.append("\n## Clan members vs clanless bots (same class, level band and activity)")
    out.append(clan_cohorts(bots, interval))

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


def clan_cohorts(bots, interval, min_hours=0.25):
    """Clan members against clanless bots, matched by class, 5 level band, activity and the gear tier at the start of each span: the
    spans between two samples of the same bot in the same activity, each put on its cohort. Gearing speed is the rise in gear tier per
    24 sim hours, so bots that started equal are compared, not bots that were already better geared. A cohort shows when both sides
    have min_hours bot-hours."""
    spans = defaultdict(lambda: {"hours": 0.0, "exp": 0, "deaths": 0, "adena": 0, "gear": 0.0, "gain": 0, "bots": set()})
    seen_column = False
    for rows in bots.values():
        for prev, cur in zip(rows, rows[1:]):
            if cur.get("clan_id") is None or prev.get("clan_id") is None:
                continue
            seen_column = True
            if prev["activity"] != cur["activity"] or (prev["clan_id"] > 0) != (cur["clan_id"] > 0):
                continue  # joined or left a clan in between: the span belongs to neither side
            if cur["t"] - prev["t"] > 2 * interval or prev["exp_total"] is None or cur["exp_total"] is None:
                continue
            hours = (cur["t"] - prev["t"]) / HOUR
            side = "clan" if cur["clan_id"] > 0 else "none"
            span = spans[(cur.get("class_name") or str(cur["class"]), (cur["level"] // 5) * 5, cur["activity"] or "-", prev["gear_tier"], side)]
            span["hours"] += hours
            span["exp"] += cur["exp_total"] - prev["exp_total"]
            span["deaths"] += max(0, cur["deaths"] - prev["deaths"])
            span["adena"] += cur["adena"] - prev["adena"]
            span["gear"] += cur["gear_tier"] * hours
            span["gain"] += cur["gear_tier"] - prev["gear_tier"]
            span["bots"].add(cur["id"])
    if not seen_column:
        return "No clan column in these samples (a run from before it). Start a new run to compare clan members with clanless bots."
    rows_out = []
    totals = {"clan": defaultdict(float), "none": defaultdict(float)}
    for (cls, band, activity, start, side), clan in sorted(spans.items()):
        none = spans.get((cls, band, activity, start, "none"))
        if side != "clan" or clan["hours"] < min_hours or not none or none["hours"] < min_hours:
            continue
        rate = lambda s, k: s[k] / s["hours"]
        rows_out.append((cls, f"{band}-{band + 4}", activity, start, f"{len(clan['bots'])} / {len(none['bots'])}", f"{24 * rate(clan, 'gain'):.2f}", f"{24 * rate(none, 'gain'):.2f}", f"{int(rate(clan, 'exp')):,}", f"{int(rate(none, 'exp')):,}", f"{rate(clan, 'deaths'):.2f}", f"{rate(none, 'deaths'):.2f}", f"{int(rate(clan, 'adena')):,}", f"{int(rate(none, 'adena')):,}", f"{rate(clan, 'gear'):.2f}", f"{rate(none, 'gear'):.2f}", f"{clan['hours']:.1f} / {none['hours']:.1f}"))
        for name, s in (("clan", clan), ("none", none)):
            for key in ("hours", "exp", "deaths", "adena", "gear", "gain"):
                totals[name][key] += s[key]
    if not rows_out:
        return "No class, level band and activity has both clan and clanless bot time yet (at least 15 min each)."
    rate = lambda s, k: s[k] / s["hours"] if s["hours"] else 0
    summary = (f"Over the matched cohorts: clan members {24 * rate(totals['clan'], 'gain'):.2f} gear tiers per 24 sim hours, {int(rate(totals['clan'], 'exp')):,} exp/h, {rate(totals['clan'], 'deaths'):.2f} deaths/h, {int(rate(totals['clan'], 'adena')):,} net adena/h, gear tier {rate(totals['clan'], 'gear'):.2f}; "
               f"clanless {24 * rate(totals['none'], 'gain'):.2f} gear tiers per 24 sim hours, {int(rate(totals['none'], 'exp')):,} exp/h, {rate(totals['none'], 'deaths'):.2f} deaths/h, {int(rate(totals['none'], 'adena')):,} net adena/h, gear tier {rate(totals['none'], 'gear'):.2f}. "
               "Net adena is after the clan tithe.")
    return summary + "\n\n" + table(["class", "levels", "activity", "gear tier at start", "bots clan / none", "clan gear tiers / 24h", "none gear tiers / 24h", "clan exp/h", "none exp/h", "clan deaths/h", "none deaths/h", "clan net adena/h", "none net adena/h", "clan gear tier", "none gear tier", "bot-hours clan / none"], rows_out)


def timeline(samples, decisions, name, fights=()):
    wanted = name.lower()
    events = [(d["t"], d.get("sim", ""), "decision", f"L{d.get('level')} {d.get('activity')} @ {d.get('zone') or d.get('town')}: {d.get('text')}") for d in decisions if (d.get("name") or "").lower() == wanted]
    events += [(f["t"], f.get("sim", ""), "fight", f"L{f.get('level')} killed {f.get('npc_name')} (L{f.get('npc_level')}) in {f.get('seconds')}s, dealt {f.get('dealt')}, took {f.get('taken')}") for f in fights if (f.get("name") or "").lower() == wanted]
    events += [(r["t"], r["sim"], "sample", f"L{r['level']} {r['activity']} @ {r['zone'] or r['town']}, adena {r['adena']:,}, deaths {r['deaths']}") for r in samples if r["name"].lower() == wanted]
    if not events:
        return f"No data for a bot named {name}."
    events.sort()
    return "\n".join(f"{sim}  {kind:8}  {text}" for _, sim, kind, text in events)


PALETTE = ["#4e79a7", "#f28e2b", "#59a14f", "#e15759", "#76b7b2", "#edc948", "#b07aa1", "#ff9da7", "#9c755f", "#bab0ac"]


def line_chart(title, series, y_label):
    """series: name -> [(x hours, y)]; an inline SVG with a legend."""
    points = [p for pts in series.values() for p in pts]
    if not points:
        return ""
    w, h, left, bottom, top, right = 760, 300, 60, 34, 16, 170
    x_max = max(p[0] for p in points) or 1
    y_max = max(p[1] for p in points) or 1
    sx = lambda x: left + (w - left - right) * x / x_max
    sy = lambda y: top + (h - top - bottom) * (1 - y / y_max)
    parts = [f'<svg viewBox="0 0 {w} {h}" role="img" aria-label="{html.escape(title)}">']
    for i in range(5):
        y = y_max * i / 4
        parts.append(f'<line class="grid" x1="{left}" x2="{w - right}" y1="{sy(y):.1f}" y2="{sy(y):.1f}"/><text class="tick" x="{left - 6}" y="{sy(y) + 4:.1f}" text-anchor="end">{y:,.0f}</text>')
    for i in range(5):
        x = x_max * i / 4
        parts.append(f'<text class="tick" x="{sx(x):.1f}" y="{h - bottom + 16}" text-anchor="middle">{round(x, 1):g}h</text>')
    for i, (name, pts) in enumerate(sorted(series.items())):
        color = PALETTE[i % len(PALETTE)]
        path = " ".join(f"{sx(x):.1f},{sy(y):.1f}" for x, y in sorted(pts))
        parts.append(f'<polyline fill="none" stroke="{color}" stroke-width="2" points="{path}"/>')
        ly = top + 14 + i * 18
        if i < 14:
            parts.append(f'<rect x="{w - right + 12}" y="{ly - 9}" width="10" height="10" fill="{color}"/><text class="legend" x="{w - right + 28}" y="{ly}">{html.escape(name)}</text>')
    parts.append(f'<text class="tick" x="{left}" y="{top - 4}">{html.escape(y_label)}</text></svg>')
    return f"<figure><figcaption>{html.escape(title)}</figcaption>{''.join(parts)}</figure>"


def bar_chart(title, items, unit=""):
    """items: [(label, value)] as horizontal bars."""
    items = [(label, value) for label, value in items if value > 0][:15]
    if not items:
        return ""
    w, row, left = 760, 22, 230
    h = row * len(items) + 10
    top_value = max(v for _, v in items)
    parts = [f'<svg viewBox="0 0 {w} {h}" role="img" aria-label="{html.escape(title)}">']
    for i, (label, value) in enumerate(items):
        y = 5 + i * row
        width = (w - left - 90) * value / top_value
        parts.append(f'<text class="legend" x="{left - 8}" y="{y + 14}" text-anchor="end">{html.escape(str(label))[:34]}</text><rect x="{left}" y="{y + 3}" width="{width:.1f}" height="{row - 8}" fill="{PALETTE[0]}"/><text class="tick" x="{left + width + 6:.1f}" y="{y + 14}">{(f"{value:,.1f}" if isinstance(value, float) else f"{value:,}")}{unit}</text>')
    parts.append("</svg>")
    return f"<figure><figcaption>{html.escape(title)}</figcaption>{''.join(parts)}</figure>"


def charts(samples):
    if not samples:
        return ""
    start = samples[0]["t"]
    level = defaultdict(lambda: defaultdict(list))
    adena = defaultdict(list)
    for row in samples:
        hours = round((row["t"] - start) / HOUR, 2)
        level[row.get("class_name") or str(row["class"])][hours].append(row["level"])
        adena[hours].append(row["adena"])
    level_series = {cls: [(x, statistics.median(v)) for x, v in by_time.items()] for cls, by_time in level.items()}
    adena_series = {"median adena": [(x, statistics.median(v)) for x, v in adena.items()]}
    activities = Counter(row["activity"] or "-" for row in samples)
    total = sum(activities.values())
    deaths = Counter()
    for rows in by_bot(samples).values():
        for prev, cur in zip(rows, rows[1:]):
            deaths[cur["zone"] or "-"] += max(0, cur["deaths"] - prev["deaths"])
    return "".join([
        line_chart("Median level by class over sim time", level_series, "level"),
        line_chart("Median adena over sim time", adena_series, "adena"),
        bar_chart("Where the time goes (share of samples)", [(a, 100 * n / total) for a, n in activities.most_common()], "%"),
        bar_chart("Deaths by zone", deaths.most_common()),
    ])


def to_html(markdown, chart_html):
    """The Markdown report (headings, tables, paragraphs) as one page, with the charts after the title."""
    body, rows = [], []

    def flush():
        if rows:
            head, *rest = rows
            body.append("<table><thead><tr>" + "".join(f"<th>{html.escape(c)}</th>" for c in head) + "</tr></thead><tbody>" + "".join("<tr>" + "".join(f"<td>{html.escape(c)}</td>" for c in r) + "</tr>" for r in rest) + "</tbody></table>")
            rows.clear()

    for line in markdown.splitlines():
        if line.startswith("|"):
            cells = [c.strip() for c in line.strip("|").split("|")]
            if not all(set(c) <= {"-"} for c in cells):
                rows.append(cells)
            continue
        flush()
        if line.startswith("# "):
            body.append(f"<h1>{html.escape(line[2:])}</h1>")
        elif line.startswith("## "):
            if chart_html:
                body.append(chart_html)
                chart_html = ""
            body.append(f"<h2>{html.escape(line[3:])}</h2>")
        elif line.strip():
            body.append(f"<p>{html.escape(line)}</p>")
    flush()
    style = """:root{--bg:#fff;--fg:#1d1d1f;--muted:#6b6b70;--line:#e3e3e8;--head:#f4f4f7}
@media (prefers-color-scheme:dark){:root{--bg:#18181b;--fg:#ececf0;--muted:#a0a0aa;--line:#33333a;--head:#222228}}
body{background:var(--bg);color:var(--fg);font:15px/1.5 system-ui,sans-serif;max-width:980px;margin:0 auto;padding:16px}
h1{font-size:24px}h2{font-size:18px;margin-top:28px}p{color:var(--muted)}
table{border-collapse:collapse;width:100%;overflow-x:auto;display:block}th,td{border-bottom:1px solid var(--line);padding:6px 8px;text-align:left;white-space:nowrap}th{background:var(--head)}
figure{margin:20px 0}figcaption{font-weight:600;margin-bottom:6px}svg{width:100%;height:auto}
.grid{stroke:var(--line)}.tick{fill:var(--muted);font-size:11px}.legend{fill:var(--fg);font-size:12px}"""
    return f"<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Living Population run report</title><style>{style}</style></head><body>{''.join(body)}</body></html>"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", type=Path, help="the folder with LivingPopulation-samples.csv and -decisions.jsonl")
    parser.add_argument("--out", type=Path, help="write the report to this file instead of the screen")
    parser.add_argument("--html", type=Path, help="also write the report as a page with charts")
    parser.add_argument("--bot", help="print one bot's timeline instead of the report")
    parser.add_argument("--stuck-hours", type=float, default=3.0, help="sim hours without change that count as stuck (default 3)")
    parser.add_argument("--max-level", type=int, default=80, help="the level cap; bots there are not counted as stuck (default 80)")
    args = parser.parse_args()
    samples, decisions = load_samples(args.folder), load_decisions(args.folder)
    fights = load_decisions(args.folder, "LivingPopulation-fights.jsonl")
    text = timeline(samples, decisions, args.bot, fights) if args.bot else report(samples, decisions, args.stuck_hours, args.max_level, fights)
    if args.html and not args.bot:
        args.html.write_text(to_html(text, charts(samples)), encoding="utf-8")
        print(f"Wrote {args.html}")
    if args.out:
        args.out.write_text(text + "\n", encoding="utf-8")
        print(f"Wrote {args.out}")
    elif not args.html:
        sys.stdout.reconfigure(encoding="utf-8")
        print(text)


if __name__ == "__main__":
    main()
