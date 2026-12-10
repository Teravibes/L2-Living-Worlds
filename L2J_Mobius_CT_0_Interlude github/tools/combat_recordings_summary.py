"""Prints a short summary of combat recorder files (game/log/combat-recordings/*.jsonl.gz).

Usage: python tools/combat_recordings_summary.py <file or folder> [more files or folders]

Shows how many records of each type there are, who controlled the actions (manual, autoplay, autouse), the
fight contexts, actions by kind, how often the chosen skill was missing from the recorded options, and per
character pseudonym the classes, levels, fights and acts. Use it to check a tester's recording before training.
"""

import collections
import glob
import gzip
import json
import os
import sys


def files_of(args):
    out = []
    for arg in args:
        if os.path.isdir(arg):
            out.extend(sorted(glob.glob(os.path.join(arg, "*.jsonl.gz"))))
        else:
            out.append(arg)
    return out


def read(path):
    """Yields the records of one file; a file cut short (server killed) yields what it holds."""
    try:
        with gzip.open(path, "rt", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue
                try:
                    yield json.loads(line)
                except json.JSONDecodeError:
                    continue
    except (EOFError, OSError):
        return


def summarize(paths):
    types = collections.Counter()
    control = collections.Counter()
    contexts = collections.Counter()
    kinds = collections.Counter()
    busy = collections.Counter()
    schemas = collections.Counter()
    missing_option = 0
    chosen_use = collections.Counter()
    games = collections.Counter()
    skill_acts = 0
    chars = collections.defaultdict(lambda: {"classes": set(), "levels": set(), "acts": 0, "fights": 0, "died": 0})
    dropped = 0
    for path in paths:
        for rec in read(path):
            kind = rec.get("r")
            types[kind] += 1
            if kind == "head":
                schemas[rec.get("schema")] += 1
                games[rec.get("game", "?")] += 1
            elif kind == "act":
                control[rec.get("ctrl")] += 1
                contexts[rec.get("ctx")] += 1
                act = rec.get("act", {})
                kinds[act.get("kind")] += 1
                char = chars[rec.get("p")]
                char["acts"] += 1
                me = rec.get("self", {})
                char["classes"].add(me.get("cls"))
                char["levels"].add(me.get("lvl"))
                if act.get("kind") == "skill":
                    skill_acts += 1
                    chosen = [o for o in rec.get("opts", []) if o.get("id") == act.get("skill")]
                    if not chosen:
                        missing_option += 1
                    elif "use" in chosen[0]:
                        chosen_use[chosen[0]["use"]] += 1
            elif kind == "tick":
                busy[rec.get("busy")] += 1
            elif kind == "fight":
                char = chars[rec.get("p")]
                char["fights"] += 1
                if rec.get("died"):
                    char["died"] += 1
            elif kind == "stats":
                dropped = max(dropped, rec.get("dropped", 0))
    print("files:", len(paths))
    print("schemas:", dict(schemas))
    print("pack versions:", dict(games))
    print("records:", dict(types))
    print("dropped (highest stats line):", dropped)
    print("acts by control:", dict(control))
    print("acts by context:", dict(contexts))
    print("acts by kind:", dict(kinds))
    print("ticks by busy:", dict(busy))
    if skill_acts:
        print("skill acts whose skill was not in the options: %d of %d" % (missing_option, skill_acts))
        if chosen_use:
            print("chosen skill's 'use' (expect mostly now):", dict(chosen_use))
    print("characters:")
    for pid, c in sorted(chars.items(), key=lambda kv: -kv[1]["acts"]):
        levels = sorted(v for v in c["levels"] if v is not None)
        span = "%s-%s" % (levels[0], levels[-1]) if levels else "?"
        print("  %s classes %s levels %s fights %d deaths %d acts %d" % (pid, sorted(v for v in c["classes"] if v is not None), span, c["fights"], c["died"], c["acts"]))


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 1
    paths = files_of(sys.argv[1:])
    if not paths:
        print("no recording files found")
        return 1
    summarize(paths)
    return 0


if __name__ == "__main__":
    sys.exit(main())
