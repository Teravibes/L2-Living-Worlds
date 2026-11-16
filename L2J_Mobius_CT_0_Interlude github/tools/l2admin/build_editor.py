#!/usr/bin/env python3
"""Builds tools/l2admin/index.html, the standalone control panel that ships, from the files in src/.

    python3 tools/l2admin/build_editor.py           rewrite index.html
    python3 tools/l2admin/build_editor.py --check   exit 1 when index.html is not what src/ builds (tests and CI)

src/index.template.html is the page. Each line of the form <!--@include name--> is replaced by the file src/name,
byte for byte, so the result is one HTML file with no dependencies, the same as before the sources were split.
Edit the files in src/, never index.html, then run this script and commit both. Every .js file in src/ must
parse on its own; when node is installed the script checks that and stops if one does not."""
import os
import re
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "src")
TEMPLATE = os.path.join(SRC, "index.template.html")
HTML = os.path.join(HERE, "index.html")
INCLUDE = re.compile(r"^<!--@include ([A-Za-z0-9._-]+)-->\n", re.M)


def read(path):
    with open(path, encoding="utf-8", newline="") as handle:
        return handle.read().replace("\r\n", "\n")


def build():
    return INCLUDE.sub(lambda match: read(os.path.join(SRC, match.group(1))), read(TEMPLATE))


def unparsable_sources():
    """The .js files in src/ that do not parse on their own, with node's message. Each file must be whole, so it can
    be linted and tested alone: a function may not open in one file and close in another. Empty when node is not
    installed (the check is skipped)."""
    node = shutil.which("node")
    if node is None:
        return []
    failed = []
    for name in sorted(os.listdir(SRC)):
        if name.endswith(".js"):
            result = subprocess.run([node, "--check", os.path.join(SRC, name)], capture_output=True, text=True)
            if result.returncode != 0:
                failed.append(name + ": " + (result.stderr.strip().splitlines() or ["does not parse"])[-1])
    return failed


def main():
    built = build()
    failed = unparsable_sources()
    if failed:
        sys.exit("tools/l2admin/src has files that do not parse on their own:\n  " + "\n  ".join(failed))
    if "--check" in sys.argv:
        if not os.path.exists(HTML) or read(HTML) != built:
            sys.exit("tools/l2admin/index.html is not what src/ builds: run python3 tools/l2admin/build_editor.py")
        print("index.html matches src/")
        return
    with open(HTML, "w", encoding="utf-8", newline="") as handle:
        handle.write(built)
    print("index.html written")


if __name__ == "__main__":
    main()
