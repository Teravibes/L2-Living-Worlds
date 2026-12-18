"""Compares the two hot hunts (Classic and V2) from the hot hunting log (game/log/LivingPopulation-hot-hunting.log).

Usage: python tools/hot_hunting_summary.py <log file or folder> [more]

The server writes one line per decision a hot living bot makes while it hunts (a pick, a kill, a death, a refused fight, a rest,
a run, a potion drunk, a heal), with the hunt that made it, and a TIME line a minute with the hunters' seconds (hunting, resting,
fighting, nothing to fight), so the two hunts compare per active bot hour. Run a world on Classic for a while, switch HotHunting to V2 in the living-population
module.ini, run it again, then point this at the log (the rotated .1 file too, if there is one). For each hunt it prints the time it
covers, the counts, kills per death and per hour, the HP bots had left at their kills, and the bots that died most.
"""

import collections
import datetime
import glob
import os
import re
import sys

EVENTS = ["KILL", "DEATH", "PICK", "REFUSE", "REST", "STAND", "RUN", "DRINK", "POTION", "HEAL", "FINISH", "LOOT_HIT", "OOM_FIGHT", "SEARCH", "LEAVE_SPOT", "STEP_BACK"]
HP_AT = re.compile(r"HP (\d+)%")
EXP_AT = re.compile(r"exp (\d+)")
RISK_AT = re.compile(r"death chance ([\d.]+)%")
POTIONS_AT = re.compile(r"^(\d+) at")
TIME_AT = re.compile(r"(\w+)=(\d+)")


def files_of(args):
    out = []
    for arg in args:
        if os.path.isdir(arg):
            out.extend(sorted(glob.glob(os.path.join(arg, "LivingPopulation-hot-hunting.log*")), reverse=True))
        else:
            out.append(arg)
    return out


def parse(lines):
    """Yields (time, mode, bot, level, event, detail) for every decision and TIME line; summary lines and broken lines are skipped."""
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
        m = modes.setdefault(mode, {"first": when, "last": when, "counts": collections.Counter(), "kill_hp": [], "deaths": collections.Counter(), "bots": set(), "seconds": collections.Counter(), "exp": 0, "risks": [], "potions": 0, "runs": collections.Counter()})
        m["first"] = min(m["first"], when)
        m["last"] = max(m["last"], when)
        if event == "TIME":
            for key, value in TIME_AT.findall(detail):
                m["seconds"][key] += int(value)
            continue
        m["counts"][event] += 1
        m["bots"].add(bot)
        if event == "KILL":
            hp = HP_AT.search(detail)
            if hp:
                m["kill_hp"].append(int(hp.group(1)))
            exp = EXP_AT.search(detail)
            if exp:
                m["exp"] += int(exp.group(1))
        elif event == "DEATH":
            m["deaths"][bot] += 1
        elif event == "PICK":
            risk = RISK_AT.search(detail)
            if risk:
                m["risks"].append(float(risk.group(1)) / 100.0)
        elif event == "POTION":
            drunk = POTIONS_AT.search(detail)
            m["potions"] += int(drunk.group(1)) if drunk else 1
        elif event == "RUN":
            m["runs"]["train" if detail.startswith("train") else "losing fight"] += 1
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
        bot_hours = m["seconds"]["hunting"] / 3600.0
        if bot_hours > 0:
            out.append("   per active bot hour (%.1f bot hours): kills %.1f, deaths %.2f, exp %.0f, potions %.1f" % (bot_hours, kills / bot_hours, deaths / bot_hours, m["exp"] / bot_hours, m["potions"] / bot_hours))
            share = lambda key: 100.0 * m["seconds"][key] / m["seconds"]["hunting"]  # noqa: E731
            out.append("   of hunting time: resting %.0f%%, fighting %.0f%%, nothing to fight %.0f%%" % (share("resting"), share("fighting"), share("idle")))
        if m["risks"]:
            out.append("   picks with a death chance: %d, expected deaths %.2f, deaths %d" % (len(m["risks"]), sum(m["risks"]), deaths))
        if m["runs"]:
            out.append("   runs: " + ", ".join("%s %d" % (why, n) for why, n in m["runs"].most_common()))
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
