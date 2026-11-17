"""Builds the item icon sheet the Server Control Panel (tools/l2admin) shows items with.

    python3 tools/build_item_icons.py --icons "F:/L2Classic/ExtractedAssets/Interlude/png/Icon"

Every item in dist/game/data/stats/items names its client icon (<set name="icon" val="icon.weapon_small_sword_i00" />).
The icons folder is the client's Icon folder exported to PNG: it may hold the files in subfolders (weapon_i, etc_i, ...)
and the file names may differ in case from the item data. Only the icons the items use are packed, each once, into one
sheet, so the panel loads a single image instead of thousands of files:

    tools/l2admin/item-icons.webp   the sheet, 32 x 32 pixels per icon, COLS icons per row
    tools/l2admin/item-icons.js     window.LP_ITEM_ICONS: the sheet layout and, per item id, the icon's place on it

Run it again after items are added or their icons change, and commit both files. Needs Pillow (pip install pillow).
"""
import argparse
import glob
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ITEMS = os.path.join(ROOT, "dist", "game", "data", "stats", "items")
OUT = os.path.join(ROOT, "tools", "l2admin")
SIZE = 32
COLS = 64
QUALITY = 90

ITEM_RE = re.compile(r'<item id="(\d+)"[^>]*>(.*?)</item>', re.S)
ICON_RE = re.compile(r'<set name="icon" val="([^"]+)"')


def item_icons():
    """{item id: icon name in lower case, without the "icon." package}."""
    icons = {}
    for path in sorted(glob.glob(os.path.join(ITEMS, "*.xml"))):
        with open(path, encoding="utf-8") as f:
            for item in ITEM_RE.finditer(f.read()):
                icon = ICON_RE.search(item.group(2))
                if icon:
                    name = icon.group(1).lower()
                    icons[int(item.group(1))] = name.split(".", 1)[1] if "." in name else name
    return icons


def icon_files(folder):
    """{icon name in lower case: path} for every PNG under the folder."""
    files = {}
    for path in glob.glob(os.path.join(folder, "**", "*.png"), recursive=True):
        files.setdefault(os.path.splitext(os.path.basename(path))[0].lower(), path)
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--icons", required=True, help="the client's Icon folder exported to PNG")
    args = parser.parse_args()
    try:
        from PIL import Image
    except ImportError:
        sys.exit("Pillow is needed: pip install pillow")

    icons = item_icons()
    files = icon_files(args.icons)
    names = sorted({n for n in icons.values() if n in files})
    missing = sorted({n for n in icons.values() if n not in files})
    place = {n: i for i, n in enumerate(names)}

    rows = (len(names) + COLS - 1) // COLS
    sheet = Image.new("RGB", (COLS * SIZE, rows * SIZE))
    for i, name in enumerate(names):
        img = Image.open(files[name]).convert("RGB")
        if img.size != (SIZE, SIZE):
            img = img.resize((SIZE, SIZE), Image.LANCZOS)
        sheet.paste(img, ((i % COLS) * SIZE, (i // COLS) * SIZE))
    sheet.save(os.path.join(OUT, "item-icons.webp"), quality=QUALITY, method=6)

    ids = {str(item): place[name] for item, name in sorted(icons.items()) if name in place}
    layout = {"src": "item-icons.webp", "size": SIZE, "cols": COLS, "count": len(names)}
    with open(os.path.join(OUT, "item-icons.js"), "w", encoding="utf-8", newline="\n") as f:
        f.write("// Built by tools/build_item_icons.py from the item data and the client's icons. Do not edit by hand.\n")
        f.write("window.LP_ITEM_ICONS = " + json.dumps(dict(layout, ids=ids), separators=(",", ":")) + ";\n")

    print(f"{len(ids)} items, {len(names)} icons on the sheet, {len(missing)} icon names without a file")
    for name in missing[:20]:
        print("  missing:", name)


if __name__ == "__main__":
    main()
