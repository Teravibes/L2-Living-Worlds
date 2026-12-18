"""Compares the two hot hunts (Classic and V2) from the hot hunting log (game/log/LivingPopulation-hot-hunting.log).

Usage: python tools/hot_hunting_summary.py <log file or folder> [more]

The server writes one line per decision a hot living bot makes while it hunts (a kill, a death, a refused fight, a rest, a run, a
potion, a heal), with the hunt that made it. Run a world on Classic for a while, switch HotHunting to V2 in the living-population
module.ini, run it again, then point this at the log (the rotated .1 file too, if there is one). For each hunt it prints the time it
covers, the counts, kills per death and per hour, the HP bots had left at their kills, and the bots that died most.
"""

import collections
import datetime
import glob
import os
import re
import sys

EVENTS = ["KILL", "DEATH", "REFUSE", "REST", "STAND", "RUN", "DRINK", "HEAL", "FINISH", "LOOT_HIT", "OOM_FIGHT", "SEARCH", "LEAVE_SPOT", "STEP_BACK"]
HP_AT = re.compile(r"HP (\d+)%")


def files_of(args):
    out = []
    for arg in args:
        if os.path.isdir(arg):
            out.extend(sorted(glob.glob(os.path.join(arg, "LivingPopulation-hot-hunting.log*")), reverse=True))
        else:
            out.append(arg)
    return out


def parse(lines):
    """Yields (time, mode, bot, level, event, detail) for every decision line; summary lines and broken lines are skipped."""
    for raw in lines:
        parts = raw.rstrip("\n").split("\t")
        if len(parts) < 6 or parts[4] == "SUMMARY":
            continue
        try:
            when = datetime.datetime.strptime(parts[0], "%Y-%m-%d %H:%M:%S")
            level = int(parts[3])
        except ValueError:
            continue
        yield when, parts[1], parts[2], level, parts[4], parts[5]


def summarize(records):
    """Returns per mode: first and last time, event counts, HP at kills, deaths by bot, bots seen."""
    modes = {}
    for when, mode, bot, level, event, detail in records:
        m = modes.setdefault(mode, {"first": when, "last": when, "counts": collections.Counter(), "kill_hp": [], "deaths": collections.Counter(), "bots": set()})
        m["first"] = min(m["first"], when)
        m["last"] = max(m["last"], when)
        m["counts"][event] += 1
        m["bots"].add(bot)
        if event == "KILL":
            hp = HP_AT.search(detail)
            if hp:
                m["kill_hp"].append(int(hp.group(1)))
        elif event == "DEATH":
            m["deaths"][bot] += 1
    return modes


def report(modes):
    out = []
    for mode in sorted(modes):
        m = modes[mode]
        hours = max((m["last"] - m["first"]).total_seconds() / 3600.0, 1e-9)
        counts = m["counts"]
        kills, deaths = counts["KILL"], counts["DEATH"]
        out.append("== %s: %s to %s (%.1f h), %d bots" % (mode, m["first"], m["last"], hours, len(m["bots"])))
        out.append("   kills %d (%.0f an hour), deaths %d (%.1f an hour), kills per death %s" % (kills, kills / hours, deaths, deaths / hours, ("%.0f" % (kills / deaths)) if deaths else "no deaths"))
        if m["kill_hp"]:
            hp = sorted(m["kill_hp"])
            out.append("   HP left at a kill: median %d%%, lowest tenth %d%%" % (hp[len(hp) // 2], hp[len(hp) // 10]))
        out.append("   " + ", ".join("%s %d" % (e.lower(), counts[e]) for e in EVENTS if e not in ("KILL", "DEATH")))
        if m["deaths"]:
            out.append("   died most: " + ", ".join("%s %d" % (bot, n) for bot, n in m["deaths"].most_common(5)))
    return "\n".join(out) if out else "no decision lines found"


def main(args):
    if not args:
        print(__doc__)
        return 2
    lines = []
    for path in files_of(args):
        with open(path, encoding="utf-8", errors="replace") as handle:
            lines.extend(handle)
    print(report(summarize(parse(lines))))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
