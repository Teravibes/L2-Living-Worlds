#!/usr/bin/env python3
"""Build the owner's review page for the Living Population hunting areas: tools/zone_review/index.html.

It reads tools/zone_review/parts.json (written by tools/build_living_zones.py together with zones.xml) and writes one
self-contained HTML page (no scripts, no external files). For each ground it shows a map of its spawns coloured by area, the entry
landing and the walk line, a table per area, the monster mix of every area side by side with why each boundary is there, and flags:
thin areas (under 10 spawns), wide level spreads, and neighbours that are alike (same mix and level) but were split only by
distance, height or width. A last section shows what an earlier pass merged or skipped, next to the ground it was merged into.

    cd "L2J_Mobius_CT_0_Interlude github"
    python3 tools/build_living_zones.py
    python3 tools/zone_review/build_zone_review.py
"""

import collections
import html
import json
import os
import re
import sys
import urllib.parse
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
ZONES_XML = os.path.join(ROOT, "dist", "game", "modules", "living-population", "data", "zones.xml")
THIN = 10  # spawns
WIDE = 6  # levels between the lowest and highest monster of an area
PALETTE = ["#0072b2", "#d55e00", "#009e73", "#cc79a7", "#e69f00", "#56b4e9", "#8c564b", "#7f7f7f", "#b3a100", "#6a3d9a", "#1b9e77", "#e7298a"]
SIGNAL_TEXT = {"mix": "different monster mix", "level": "level step", "distance": "far apart", "height": "different floor or height", "span": "alike, but together too wide"}

CSS = """
:root{--bg:#fbfaf7;--fg:#1d1d1b;--mute:#6b6a64;--line:#dcd9d0;--card:#fff;--warn:#b45309;--bad:#b91c1c;--ok:#15803d}
@media (prefers-color-scheme:dark){:root{--bg:#161614;--fg:#ecebe6;--mute:#9b9a92;--line:#33322e;--card:#1e1e1b;--warn:#f0a050;--bad:#f08080;--ok:#6fcf8f}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:15px/1.45 system-ui,sans-serif}
main{max-width:1100px;margin:0 auto;padding:16px}h1{font-size:1.5rem}h2{font-size:1.2rem;margin:0}h3{font-size:1rem;margin:14px 0 6px}
section.g{background:var(--card);border:1px solid var(--line);border-radius:8px;padding:12px 14px;margin:14px 0}
.mute{color:var(--mute)}.warn{color:var(--warn)}.bad{color:var(--bad)}.ok{color:var(--ok)}
table{border-collapse:collapse;width:100%;font-size:.88rem;margin:6px 0}th,td{border-bottom:1px solid var(--line);padding:4px 6px;text-align:left;vertical-align:top}
th{color:var(--mute);font-weight:600}td.n,th.n{text-align:right;white-space:nowrap}
.map{width:100%;height:auto;background:var(--bg);border:1px solid var(--line);border-radius:6px}
.sw{display:inline-block;width:.8em;height:.8em;border-radius:50%;margin-right:5px;vertical-align:baseline}
.flags span{display:inline-block;border:1px solid var(--warn);color:var(--warn);border-radius:10px;padding:0 8px;margin:2px 4px 2px 0;font-size:.8rem}
.cols{display:grid;grid-template-columns:minmax(0,1fr);gap:12px}@media(min-width:900px){.cols{grid-template-columns:minmax(0,1.2fr) minmax(0,1fr)}}
.scroll{overflow-x:auto}nav a{margin-right:10px}code{background:var(--line);padding:0 4px;border-radius:3px}
"""


def area_id(name):
    """The page's id for an area; the control panel's Population map links here with the same rule (bnavSlug in tools/l2admin/src/navlayers.js)."""
    return "z-" + re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")


def map_link(name):
    """A link that opens the control panel's Population map on this area (its bot navigation layer)."""
    return '<a href="../l2admin/index.html#navzone=%s">map</a>' % esc(urllib.parse.quote(name, safe=""))


def esc(value):
    return html.escape(str(value), quote=True)


def colour(i):
    return PALETTE[i % len(PALETTE)]


def project(points, width=640, height=400, pad=24):
    """Map world (x, y) to svg pixels, one scale for both axes (north, the smaller y, is up)."""
    xs, ys = [p[0] for p in points], [p[1] for p in points]
    min_x, max_x, min_y, max_y = min(xs), max(xs), min(ys), max(ys)
    span = max(max_x - min_x, max_y - min_y, 1000)
    scale = min((width - 2 * pad) / span, (height - 2 * pad) / span)
    off_x = (width - scale * (max_x - min_x)) / 2
    off_y = (height - scale * (max_y - min_y)) / 2
    return lambda x, y: (off_x + scale * (x - min_x), off_y + scale * (y - min_y)), scale


def svg_ground(ground):
    parts = ground["parts"]
    landing = ground["landing"]
    everything = [p for part in parts for p in part["points"]] + [landing]
    to_px, scale = project(everything)
    out = ['<svg class="map" viewBox="0 0 640 400" role="img" aria-label="Spawn map of %s">' % esc(ground["name"])]
    lx, ly = to_px(landing[0], landing[1])
    for i, part in enumerate(parts):
        if part["spots"]:
            sx, sy = to_px(part["spots"][0][0], part["spots"][0][1])
            out.append('<line x1="%.1f" y1="%.1f" x2="%.1f" y2="%.1f" stroke="%s" stroke-width="1.5" stroke-dasharray="5 4" opacity=".75"/>' % (lx, ly, sx, sy, colour(i)))
    for i, part in enumerate(parts):
        names = {m[0]: m[1] for m in part["monsters"]}
        for p in part["points"]:
            x, y = to_px(p[0], p[1])
            out.append('<circle cx="%.1f" cy="%.1f" r="%.1f" fill="%s" fill-opacity=".72" stroke="#fff" stroke-width=".6"><title>%s, level %d, %d spawn(s), z %d</title></circle>' % (x, y, 3 + min(4, p[4] ** 0.5), colour(i), esc(names.get(p[3], p[3])), p[5], p[4], p[2]))
        for s in part["spots"][:1]:
            x, y = to_px(s[0], s[1])
            out.append('<text x="%.1f" y="%.1f" font-size="13" font-weight="700" text-anchor="middle" fill="%s" stroke="#fff" stroke-width="3" paint-order="stroke">%d</text>' % (x, y - 8, colour(i), part["area"]))
    out.append('<polygon points="%.1f,%.1f %.1f,%.1f %.1f,%.1f" fill="#111" stroke="#fff"><title>Entry landing (%s, %d adena)</title></polygon>' % (lx, ly - 9, lx - 8, ly + 6, lx + 8, ly + 6, esc(ground["teleports"][0]["town"]), ground["teleports"][0]["fee"]))
    out.append('<text x="%.1f" y="%.1f" font-size="11" text-anchor="middle" fill="currentColor">entry</text>' % (lx, ly + 19))
    # a 2000-unit scale bar
    out.append('<line x1="16" y1="386" x2="%.1f" y2="386" stroke="currentColor"/><text x="%.1f" y="382" font-size="10" fill="currentColor">2000</text>' % (16 + 2000 * scale, 20 + 2000 * scale))
    out.append("</svg>")
    return "".join(out)


def mix_text(part, limit=6):
    total = max(1, part["spawns"])
    shown = ["%s %d" % (esc(m[1]), m[2]) for m in part["monsters"][:limit]]
    more = len(part["monsters"]) - limit
    return ", ".join(shown) + (" and %d more" % more if more > 0 else "")


def flags_of(ground, rule):
    flags = []
    many = len(ground["parts"]) > 1
    for part in ground["parts"]:
        if many and part["spawns"] < THIN:
            flags.append("thin: %s has %d spawns" % (part["name"].split(": ")[-1], part["spawns"]))
        if part["levelMax"] - part["levelMin"] > WIDE:
            flags.append("wide level spread: %s monsters are level %d to %d" % (part["name"].split(": ")[-1], part["levelMin"], part["levelMax"]))
    for pair in ground["pairs"]:
        if pair["overlap"] >= rule["mixSame"] and pair["levelStep"] < rule["levelStep"] and set(pair["signals"]) <= {"distance", "span"}:
            flags.append("split only by %s: %s and %s have the same mix (%d%% alike, %.1f levels apart)" % ("distance" if "distance" in pair["signals"] else pair["signals"][0], pair["a"].split(": ")[-1], pair["b"].split(": ")[-1], round(100 * pair["overlap"]), pair["levelStep"]))
    return flags


def mix_matrix(ground):
    parts = ground["parts"]
    totals = collections.Counter()
    shares = []
    for part in parts:
        total = max(1, part["spawns"])
        row = {m[0]: (m[1], m[2] / total, m[3]) for m in part["monsters"]}
        shares.append(row)
        for npc_id, (_name, share, _level) in row.items():
            totals[npc_id] += share
    kinds = [k for k, _v in totals.most_common(10)]
    names = {}
    for row in shares:
        for k, (name, _share, level) in row.items():
            names[k] = (name, level)
    head = "".join('<th class="n"><span class="sw" style="background:%s"></span>%d</th>' % (colour(i), part["area"]) for i, part in enumerate(parts))
    rows = []
    for k in kinds:
        cells = "".join('<td class="n">%s</td>' % (("%d%%" % round(100 * shares[i][k][1])) if k in shares[i] else '<span class="mute">.</span>') for i in range(len(parts)))
        rows.append("<tr><td>%s <span class=\"mute\">lv %d</span></td>%s</tr>" % (esc(names[k][0]), names[k][1], cells))
    if len(totals) > len(kinds):
        rows.append('<tr><td class="mute">%d other kinds</td>%s</tr>' % (len(totals) - len(kinds), "".join('<td class="n mute">%d%%</td>' % round(100 * sum(sh for kk, (_n, sh, _l) in shares[i].items() if kk not in kinds)) for i in range(len(parts)))))
    return '<div class="scroll"><table><tr><th>Monster mix (share of the area\'s spawns)</th>%s</tr>%s</table></div>' % (head, "".join(rows))


def ground_section(ground, rule, index):
    parts = ground["parts"]
    flags = flags_of(ground, rule)
    out = ['<section class="g" id="g%d">' % index]
    out.append("<h2>%s <span class=\"mute\">levels %d-%d, %d area%s</span></h2>" % (esc(ground["name"]), ground["minLevel"], ground["maxLevel"], len(parts), "" if len(parts) == 1 else "s"))
    tp = ground["teleports"][0]
    out.append('<p class="mute">Entry: %s gatekeeper, %d adena, lands at %d, %d.</p>' % (esc(tp["town"]), tp["fee"], tp["x"], tp["y"]))
    if flags:
        out.append('<div class="flags">%s</div>' % "".join("<span>%s</span>" % esc(f) for f in flags))
    out.append('<div class="cols"><div>%s</div><div>' % svg_ground(ground))
    out.append("<table><tr><th>Area</th><th>Levels</th><th>Walk</th></tr>")
    for i, part in enumerate(parts):
        out.append('<tr><td><span class="sw" style="background:%s"></span>%s</td><td>%d-%d</td><td class="n">%d</td></tr>' % (colour(i), esc(part["name"].split(": ")[-1]) if len(parts) > 1 else "whole ground", part["minLevel"], part["maxLevel"], part["walkToFirstSpot"]))
    out.append('</table><p class="mute">Areas are numbered by walk order from the entry; the dashed lines are the walk from the landing to each area\'s first spot (units, as the game counts them). Dot size follows the spawn count.</p></div></div>')
    out.append('<div class="scroll"><table><tr><th>Area</th><th>Levels</th><th>Monsters (spawn count)</th><th class="n">Spawns</th><th class="n">Spots</th><th class="n">Capacity</th><th class="n">Walk to first spot</th><th class="n">Mean walk</th></tr>')
    for i, part in enumerate(parts):
        label = esc(part["label"])
        desc = (' <em>"%s"</em>' % esc(part["description"])) if part["description"] else ""
        mob = "mobs ~%.1f" % part["mobLevel"]
        warn = ' class="warn"' if (len(parts) > 1 and part["spawns"] < THIN) else ""
        out.append('<tr id="%s"><td><span class="sw" style="background:%s"></span><b>%s</b> %s<br><span class="mute">main: %s%s</span></td><td>%d-%d<br><span class="mute">%s</span></td><td>%s</td><td class="n"><span%s>%d</span></td><td class="n">%d</td><td class="n">%d</td><td class="n">%d</td><td class="n">%d</td></tr>' % (
            area_id(part["name"]), colour(i), esc(part["name"]), map_link(part["name"]), label, desc, part["minLevel"], part["maxLevel"], mob, mix_text(part), warn, part["spawns"], len(part["spots"]), part["capacity"], part["walkToFirstSpot"], part["walkMean"]))
    out.append("</table></div>")
    if len(parts) > 1:
        out.append("<h3>Why the boundaries are there</h3>")
        out.append(mix_matrix(ground))
        out.append('<div class="scroll"><table><tr><th>Neighbours</th><th>Reason</th><th class="n">Mix alike</th><th class="n">Level step</th><th class="n">Gap</th></tr>')
        for pair in sorted(ground["pairs"], key=lambda q: (set(q["signals"]) <= {"distance", "height"}, -q["overlap"])):
            if set(pair["signals"]) <= {"distance", "height"} and len(parts) > 5:
                continue  # far apart: nothing to compare (the table would list every pair of a big ground)
            out.append("<tr><td>%s and %s</td><td>%s</td><td class=\"n\">%d%%</td><td class=\"n\">%.1f</td><td class=\"n\">%d</td></tr>" % (esc(pair["a"].split(": ")[-1]), esc(pair["b"].split(": ")[-1]), esc(", ".join(SIGNAL_TEXT[s] for s in pair["signals"])), round(100 * pair["overlap"]), pair["levelStep"], pair["gap"]))
        out.append("</table></div>")
    out.append("</section>")
    return "".join(out)


def svg_check(check):
    mine = check["points"]
    other = check["targetPoints"]
    again = check["recentered"]["points"]
    dest = check["destPoint"]
    everything = [p for p in mine + other + again] + [dest]
    to_px, scale = project(everything)
    out = ['<svg class="map" viewBox="0 0 640 400" role="img" aria-label="%s">' % esc(check["label"])]
    for p in other:
        x, y = to_px(p[0], p[1])
        out.append('<circle cx="%.1f" cy="%.1f" r="3.5" fill="#888" fill-opacity=".55"><title>%s: level %d, z %d</title></circle>' % (x, y, esc(check["target"] or ""), p[5], p[2]))
    if check["kind"] == "skipped":
        for p in again:
            x, y = to_px(p[0], p[1])
            out.append('<circle cx="%.1f" cy="%.1f" r="3" fill="none" stroke="#d55e00" stroke-width="1.2"><title>re-centered: level %d, z %d</title></circle>' % (x, y, p[5], p[2]))
    for p in mine:
        x, y = to_px(p[0], p[1])
        out.append('<circle cx="%.1f" cy="%.1f" r="4.5" fill="#0072b2" fill-opacity=".8" stroke="#fff" stroke-width=".6"><title>level %d, %d spawn(s), z %d</title></circle>' % (x, y, p[5], p[4], p[2]))
    dx, dy = to_px(dest[0], dest[1])
    out.append('<polygon points="%.1f,%.1f %.1f,%.1f %.1f,%.1f %.1f,%.1f" fill="#111" stroke="#fff"><title>destination point</title></polygon>' % (dx, dy - 9, dx + 9, dy, dx, dy + 9, dx - 9, dy))
    land = check["targetLanding"]
    if land:
        lx, ly = to_px(land["x"], land["y"])
        out.append('<polygon points="%.1f,%.1f %.1f,%.1f %.1f,%.1f" fill="#555" stroke="#fff"><title>%s landing</title></polygon>' % (lx, ly - 8, lx - 7, ly + 5, lx + 7, ly + 5, esc(check["target"])))
    out.append('<line x1="16" y1="386" x2="%.1f" y2="386" stroke="currentColor"/><text x="%.1f" y="382" font-size="10" fill="currentColor">2000</text></svg>' % (16 + 2000 * scale, 20 + 2000 * scale))
    return "".join(out)


def z_bands(points):
    bands = collections.Counter(int(p[2] // 500) * 500 for p in points)
    return ", ".join("%d: %d" % (z, n) for z, n in sorted(bands.items())) or "none"


def check_section(check):
    out = ['<section class="g">']
    if "error" in check:
        return '<section class="g"><h2>%s</h2><p class="bad">%s</p></section>' % (esc(check["label"]), esc(check["error"]))
    tag = "merged into %s" % esc(check["target"]) if check["kind"] == "merged" else "skipped as thin"
    out.append("<h2>%s <span class=\"mute\">%s</span></h2>" % (esc(check["label"]), tag))
    out.append("<p>%s</p>" % esc(check["note"]))
    cls = "warn" if check["proposeSeparate"] else "ok"
    out.append('<p class="%s"><b>%s</b></p>' % (cls, esc(check["verdict"])))
    out.append('<div class="cols"><div>%s<p class="mute">Blue: spawns around the destination (black diamond) of levels %d-%d%s. Grey: the spawns of %s. %s</p></div><div>' % (
        svg_check(check), check["minLevel"], check["maxLevel"], " (picked: the busiest 5 levels there)" if check["autoBand"] else "", esc(check["target"] or "no ground"),
        "Orange rings: the same band with the center moved to the densest spot of its monsters within 12000." if check["kind"] == "skipped" else "Grey triangle: that ground's landing."))
    rows = [
        ("Spawns around the destination (6000 reach)", check["spawns"]),
        ("Of these, also in %s (same monster, same spot)" % (check["target"] or "the target"), check["shared"]),
        ("Of these, in some ground of the catalog", check["coveredAnywhere"]),
        ("In no ground at all", check["uniqueAnywhere"]),
        ("Near a spawn of the target on the same floor (within 1500 and 800 height)", check["sameFloorNear"]),
        ("Near a spawn of the target on another floor (within 1500, over 800 apart in height)", check["otherFloorNear"]),
    ]
    if check["kind"] == "skipped":
        rows.append(("With the center moved to the densest spot (spawns / in no other ground)", "%d / %d" % (check["recentered"]["spawns"], check["recentered"]["spawns"] - check["recentered"].get("coveredAnywhere", 0))))
    out.append("<table>" + "".join('<tr><td>%s</td><td class="n">%s</td></tr>' % (esc(a), esc(b)) for a, b in rows) + "</table>")
    out.append('<p class="mute">Height (z) of the spawns, in 500s: %s.<br>Height of the target ground: %s.</p>' % (esc(z_bands(check["points"])), esc(z_bands(check["targetPoints"]))))
    out.append("<p><b>Monsters here:</b> %s</p>" % ", ".join("%s %d (lv %d)" % (esc(m[1]), m[2], m[3]) for m in check["monsters"][:10]))
    out.append("</div></div></section>")
    return "".join(out)


def main():
    data = json.load(open(os.path.join(HERE, "parts.json"), encoding="utf-8"))
    grounds = sorted(data["grounds"], key=lambda g: (g["minLevel"], g["maxLevel"], g["name"]))
    rule = data["rule"]
    zones = ET.parse(ZONES_XML).getroot()
    in_catalog = sum(1 for _z in zones.iter("zone"))
    parts = sum(len(g["parts"]) for g in grounds)
    signals = collections.Counter()
    for g in grounds:
        for pair in g["pairs"]:
            if len(g["parts"]) > 1:
                signals["+".join(pair["signals"])] += 1
    flagged = sum(1 for g in grounds if flags_of(g, rule))
    split = sum(1 for g in grounds if len(g["parts"]) > 1)
    page = ["<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Hunting areas review</title><style>%s</style></head><body><main>" % CSS]
    page.append("<h1>Hunting areas review</h1>")
    page.append('<p>%d grounds became %d areas (%d grounds split, %d stayed whole). The catalog also holds the 5 newbie grounds, unsplit (%d zones in all). %d grounds carry a flag.</p>' % (len(grounds), parts, split, len(grounds) - split, in_catalog, flagged))
    page.append("<h3>How areas are made</h3><p>Spawns are binned into %(cell)d-unit cells per height band (%(zBand)d). Neighbouring groups are joined, most alike first, when they lie within %(mergeGap)d on the map and %(zLink)d in height, their monster mixes overlap by at least %(mixPct)d%% (the sum over monster kinds of the smaller share), their average levels differ by less than %(levelStep)d, and the result is no wider than %(maxSpan)d. A different mix or a level step is a boundary even where spawns touch. Each group's mix also counts the spawns within %(halo)d of it. Nothing is folded away for being small: a thin area that differs in mix or level stays its own zone (listed under Thin areas). Areas are numbered by walk order from the entry. Decisions live in <code>OVERRIDES</code> in <code>tools/build_living_zones.py</code>.</p>" % dict(rule, mixPct=round(100 * rule["mixSame"])))
    page.append("<p class=\"mute\">Boundaries between area pairs in split grounds: %s.</p>" % esc(", ".join("%s %d" % (SIGNAL_TEXT.get(k, k) if "+" not in k else " + ".join(SIGNAL_TEXT[x] for x in k.split("+")), n) for k, n in signals.most_common())))
    proposed = [o for o in data["overrides"] if o.get("proposed")]
    thin = [(g, part) for g in grounds for part in g["parts"] if part["spawns"] < THIN]
    long_walks = [(g, part) for g in grounds for part in g["parts"] if part["walkToFirstSpot"] > rule["longWalk"]]
    page.append('<nav><a href="#long">Long walks (%d)</a> <a href="#thin">Thin areas (%d)</a> <a href="#checks">Merged or skipped</a> <a href="#proposed">Proposed overrides (%d)</a></nav>' % (len(long_walks), len(thin), len(proposed)))
    page.append('<h2 id="long">Long walks</h2><p>Areas more than %d from the gatekeeper landing. A bot walks there in a straight line (no route data tells what lies between), so a bot may need long to arrive or get stuck on the way. They stay in the catalog.</p><div class="scroll"><table><tr><th>Area</th><th>Levels</th><th class="n">Walk-in</th></tr>' % rule["longWalk"])
    for g, part in sorted(long_walks, key=lambda gp: -gp[1]["walkToFirstSpot"]):
        page.append('<tr><td><a href="#g%d">%s</a></td><td>%d-%d</td><td class="n">%d</td></tr>' % (grounds.index(g), esc(part["name"]), part["minLevel"], part["maxLevel"], part["walkToFirstSpot"]))
    page.append("</table></div>")
    page.append('<h2 id="thin">Thin areas</h2><p>Areas under %d spawns. They stay in the catalog: a bot that finds one poor simply never picks it (its kills per minute are capped by its respawns, its capacity is at least 3, and its experience, risk and crowding are scored like any zone).</p><div class="scroll"><table><tr><th>Area</th><th>Levels</th><th class="n">Spawns</th><th>Monsters</th></tr>' % THIN)
    for g, part in thin:
        page.append('<tr><td><a href="#g%d">%s</a></td><td>%d-%d</td><td class="n">%d</td><td>%s</td></tr>' % (grounds.index(g), esc(part["name"]), part["minLevel"], part["maxLevel"], part["spawns"], mix_text(part, 4)))
    page.append("</table></div>")
    for i, g in enumerate(grounds):
        page.append(ground_section(g, rule, i))
    page.append('<h1 id="checks">Merged or skipped</h1><p>What an earlier pass folded into another ground or left out as thin, measured again. Heights are compared too: a ground that sits on another floor is not swallowed by the one above it.</p>')
    for check in data.get("checks", []):
        page.append(check_section(check))
    page.append('<h1 id="proposed">Proposed overrides</h1><p>%s To accept one, delete <code>"proposed": True</code> in <code>OVERRIDES</code> and re-run the generators.</p><table><tr><th>Action</th><th>Ground</th><th>Entry</th></tr>' % ("Not applied." if proposed else "None are waiting: the owner accepted every proposal, and every place with monsters is in the catalog."))
    for o in proposed:
        page.append("<tr><td>%s</td><td>%s</td><td>%s</td></tr>" % (esc(o["action"]), esc(o["ground"] or "-"), esc(o["area"][0] if o.get("area") else "")))
    page.append("</table></main></body></html>")
    out = os.path.join(HERE, "index.html")
    open(out, "w", encoding="utf-8", newline="\n").write("\n".join(page) + "\n")
    print("Wrote %s (%d grounds, %d areas, %d checks)" % (os.path.relpath(out, ROOT), len(grounds), parts, len(data.get("checks", []))))
    return 0


if __name__ == "__main__":
    sys.exit(main())
