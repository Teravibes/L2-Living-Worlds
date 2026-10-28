#!/usr/bin/env python3
"""Writes the shipped .ini values into tools/l2admin/index.html as INI_DEFAULTS, so the config editor can reset any
setting to what the project ships.

    python3 tools/gen_ini_defaults.py           rewrite the block in index.html
    python3 tools/gen_ini_defaults.py --check   exit 1 when the block is out of date (used by tests/run_all.sh and CI)

Keys follow the editor's own file keys: the file's base name (the shortest path wins when a name repeats, as in the
editor's scan of config/ and config/Custom/), plus living-population/module.ini and clans.ini. A key listed twice in one file takes its
last line, like the editor's parser. Run it again whenever a shipped .ini changes."""
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CONFIG = os.path.join(ROOT, "dist", "game", "config")
MODULE_INI = os.path.join(ROOT, "dist", "game", "modules", "living-population", "config", "module.ini")
CLANS_INI = os.path.join(ROOT, "dist", "game", "modules", "living-population", "config", "clans.ini")
HTML = os.path.join(ROOT, "tools", "l2admin", "index.html")
BEGIN = "/*INI_DEFAULTS_BEGIN*/"
END = "/*INI_DEFAULTS_END*/"
KV = re.compile(r"^(\s*)([^#;\s=][^=]*?)(\s*=\s*)(.*)$")  # same pattern as the editor's KV_RE


def read_ini(path):
    values = {}
    with open(path, encoding="utf-8", errors="replace") as handle:
        for raw in handle.read().replace("\r\n", "\n").split("\n"):
            match = KV.match(raw)
            if match and not raw.lstrip().startswith("#"):
                values[match.group(2).strip()] = match.group(4).strip()
    return values


def collect():
    found = {}  # base name -> (relative path, values)
    for name in sorted(os.listdir(CONFIG)):
        full = os.path.join(CONFIG, name)
        paths = []
        if os.path.isfile(full) and name.lower().endswith(".ini"):
            paths.append((name, full))
        elif os.path.isdir(full):
            for sub in sorted(os.listdir(full)):
                if sub.lower().endswith(".ini") and os.path.isfile(os.path.join(full, sub)):
                    paths.append((name + "/" + sub, os.path.join(full, sub)))
        for rel, path in paths:
            base = os.path.basename(path)
            if base not in found or len(rel) < len(found[base][0]):
                found[base] = (rel, read_ini(path))
    defaults = {base: values for base, (_, values) in found.items()}
    defaults["living-population/module.ini"] = read_ini(MODULE_INI)
    defaults["living-population/clans.ini"] = read_ini(CLANS_INI)
    return {base: dict(sorted(defaults[base].items())) for base in sorted(defaults)}


def block():
    # One key per line, so two branches that each change a different .ini merge without a conflict in index.html.
    text = json.dumps(collect(), ensure_ascii=False, indent=0, separators=(",", ":")).replace("</", "<\\/")
    return BEGIN + "const INI_DEFAULTS=" + text + ";" + END


def main():
    with open(HTML, encoding="utf-8", newline="") as handle:
        html = handle.read()
    start, stop = html.find(BEGIN), html.find(END)
    if start < 0 or stop < 0:
        sys.exit("index.html has no INI_DEFAULTS markers")
    updated = html[:start] + block() + html[stop + len(END):]
    if "--check" in sys.argv:
        if updated != html:
            sys.exit("INI_DEFAULTS in tools/l2admin/index.html is out of date: run python3 tools/gen_ini_defaults.py")
        print("INI_DEFAULTS up to date")
        return
    with open(HTML, "w", encoding="utf-8", newline="") as handle:
        handle.write(updated)
    print("INI_DEFAULTS written")


if __name__ == "__main__":
    main()
