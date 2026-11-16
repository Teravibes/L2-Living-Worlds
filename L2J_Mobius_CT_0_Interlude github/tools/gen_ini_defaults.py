#!/usr/bin/env python3
"""Writes the shipped .ini values into tools/l2admin/src/config.js as INI_DEFAULTS and rebuilds tools/l2admin/index.html,
so the config editor can reset any setting to what the project ships.

    python3 tools/gen_ini_defaults.py           rewrite the block in src/config.js and rebuild index.html
    python3 tools/gen_ini_defaults.py --check   exit 1 when the block or index.html is out of date (tests/run_all.sh and CI)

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
SOURCE = os.path.join(ROOT, "tools", "l2admin", "src", "config.js")
sys.path.insert(0, os.path.join(ROOT, "tools", "l2admin"))
import build_editor  # noqa: E402  (builds index.html from tools/l2admin/src)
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
    # One key per line, so two branches that each change a different .ini merge without a conflict in config.js.
    text = json.dumps(collect(), ensure_ascii=False, indent=0, separators=(",", ":")).replace("</", "<\\/")
    return BEGIN + "const INI_DEFAULTS=" + text + ";" + END


def main():
    with open(SOURCE, encoding="utf-8", newline="") as handle:
        source = handle.read()
    start, stop = source.find(BEGIN), source.find(END)
    if start < 0 or stop < 0:
        sys.exit("tools/l2admin/src/config.js has no INI_DEFAULTS markers")
    updated = source[:start] + block() + source[stop + len(END):]
    if "--check" in sys.argv:
        if updated != source:
            sys.exit("INI_DEFAULTS in tools/l2admin/src/config.js is out of date: run python3 tools/gen_ini_defaults.py")
        failed = build_editor.unparsable_sources()
        if failed:
            sys.exit("tools/l2admin/src has files that do not parse on their own:\n  " + "\n  ".join(failed))
        with open(build_editor.HTML, encoding="utf-8", newline="") as handle:
            if handle.read().replace("\r\n", "\n") != build_editor.build():
                sys.exit("tools/l2admin/index.html is not what src/ builds: run python3 tools/gen_ini_defaults.py")
        print("INI_DEFAULTS up to date")
        return
    with open(SOURCE, "w", encoding="utf-8", newline="") as handle:
        handle.write(updated)
    with open(build_editor.HTML, "w", encoding="utf-8", newline="") as handle:
        handle.write(build_editor.build())
    print("INI_DEFAULTS written")


if __name__ == "__main__":
    main()
