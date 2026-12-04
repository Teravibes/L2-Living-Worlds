"""Static data validators: find datapack and script bugs from the files alone (no server, no DB). Sibling of tools/quest_validator.py.

Usage: python3 tools/data_validators/run.py [game_folder] [--only AREA_OR_CHECK,...] [--json out.json] [--all]
game_folder is the folder holding dist/ (default: two levels up). Exit 1 when anything is found.

Each check_<area>.py module defines:
  AREA      short name (scripts, html, refs, economy, config, spawns, bots)
  CHECKS    {CHECK_NAME: one line saying what it catches and the Java that makes it a bug}
  REVIEWED  {(CHECK_NAME, key): reason}  hits read by hand and found correct; printed only with --all
  scan(ix)  -> list of finding dicts: {check, key, file, line, message}
"""

import importlib.util
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from index import Index  # noqa: E402


def modules():
    for f in sorted(HERE.glob("check_*.py")):
        spec = importlib.util.spec_from_file_location(f.stem, f)
        m = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(m)
        yield m


def run(game, only=None, show_reviewed=False):
    ix = Index(game)
    out = []
    for m in modules():
        if only and m.AREA not in only and not (set(m.CHECKS) & only):
            continue
        try:
            found = list(m.scan(ix))
        except Exception as e:  # one broken module must not hide every other module's findings
            found = [{"check": "CHECK_CRASH", "key": m.AREA, "file": getattr(m, "__file__", m.AREA), "line": 0, "message": repr(e)}]
        for f in found:
            if only and m.AREA not in only and f["check"] not in only:
                continue
            reviewed = m.REVIEWED.get((f["check"], f["key"]))
            if reviewed and not show_reviewed:
                continue
            f = dict(f, area=m.AREA, reviewed=reviewed)
            if f not in out:
                out.append(f)
    return out


def main(argv):
    game, out_json, only, show_reviewed = HERE.parent.parent, None, None, False
    args = list(argv)
    while args:
        a = args.pop(0)
        if a == "--json":
            out_json = args.pop(0)
        elif a == "--all":
            show_reviewed = True
        elif a == "--only":
            only = set(args.pop(0).split(","))
        else:
            game = Path(a)
    findings = sorted(run(game, only, show_reviewed), key=lambda f: (f["area"], f["check"], f["file"], f["line"]))
    for f in findings:
        tag = f"  [REVIEWED: {f['reviewed']}]" if f["reviewed"] else ""
        print(f'{f["check"]:<24} {f["file"]}:{f["line"]}  {f["message"]}{tag}')
    counts = {}
    for f in findings:
        counts[f["check"]] = counts.get(f["check"], 0) + 1
    print(", ".join(f"{k} {v}" for k, v in sorted(counts.items())) or "clean", file=sys.stderr)
    if out_json:
        Path(out_json).write_text(json.dumps([{k: (str(v) if isinstance(v, Path) else v) for k, v in f.items()} for f in findings], indent=1))
    return 1 if any(not f["reviewed"] for f in findings) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
