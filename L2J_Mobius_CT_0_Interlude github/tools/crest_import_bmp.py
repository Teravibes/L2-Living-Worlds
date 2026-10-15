#!/usr/bin/env python3
"""Import a folder of clan crest BMPs and a folder of alliance crest BMPs as bot crest sets.

Each clan image (16x12) becomes data/crests/clan-NNNN/ with pledge_16x12.png and .dds.

Each alliance image (24x12) is the ally crest and the clan crest side by side, the way the client
shows them next to a name: the left 8 columns are the ally crest and the right 16 columns the clan
crest. It becomes data/crests/ally-NNNN/ with ally_8x12, pledge_16x12 and pledge_large_24x12 (the
whole picture, used as the editor preview). An alliance and its leader clan both point at the same
ally-NNNN set, so the leader shows the full picture.

Images that are not exactly 16x12 or 24x12 are resized (nearest neighbour). Exact duplicate images
are skipped. Sets are numbered in natural file name order.

Requirements: Python 3 and Pillow. Uses the DXT1 encoder in crest_png_to_dds.py.

Usage:
    python3 tools/crest_import_bmp.py <clan_dir> <alliance_dir> [crests_dir]
"""
import re
import sys
from pathlib import Path

from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
from crest_png_to_dds import convert  # noqa: E402


def _natural_key(path):
    return [int(t) if t.isdigit() else t for t in re.split(r"(\d+)", path.name.lower())]


def _load(path, size):
    img = Image.open(path).convert("RGB")
    if img.size != size:
        img = img.resize(size, Image.NEAREST)
    return img


def _write(set_dir, name, img):
    png = set_dir / (name + ".png")
    img.save(png)
    convert(png)


def _import(src, prefix, size, out_root, writer):
    seen = set()
    n = 0
    skipped = 0
    for path in sorted(src.glob("*.bmp"), key=_natural_key):
        img = _load(path, size)
        data = img.tobytes()
        if data in seen:
            skipped += 1
            continue
        seen.add(data)
        n += 1
        set_dir = out_root / f"{prefix}-{n:04d}"
        set_dir.mkdir(parents=True, exist_ok=True)
        writer(set_dir, img)
    print(f"{prefix}: {n} set(s) written, {skipped} duplicate(s) skipped")


def _clan_writer(set_dir, img):
    _write(set_dir, "pledge_16x12", img)


def _ally_writer(set_dir, img):
    _write(set_dir, "ally_8x12", img.crop((0, 0, 8, 12)))
    _write(set_dir, "pledge_16x12", img.crop((8, 0, 24, 12)))
    _write(set_dir, "pledge_large_24x12", img)


def main(argv):
    if len(argv) < 3:
        print(__doc__)
        return 1
    clan_dir, ally_dir = Path(argv[1]), Path(argv[2])
    if len(argv) > 3:
        out_root = Path(argv[3])
    else:
        out_root = Path(__file__).resolve().parent.parent / "dist" / "game" / "data" / "crests"
    _import(clan_dir, "clan", (16, 12), out_root, _clan_writer)
    _import(ally_dir, "ally", (24, 12), out_root, _ally_writer)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
