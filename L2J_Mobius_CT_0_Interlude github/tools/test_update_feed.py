"""Serve a private test copy of the update feed on this PC, for testing the launcher.

Nothing here touches the feed players use. Put the build files in one folder
(unzip the workflow artifacts into it):

    L2J-Offline-Patch.zip       server patch      -> releases.json, <version>-patch
    L2J-Offline-OneClick.zip    full pack (optional)
    LivingWorld-launcher.zip    launcher folder   -> launcher.json
    LivingWorld.exe             bridge exe        -> launcher.json, and linked on <version>
    launcher-version.txt        launcher version

then run, for example:

    py tools/test_update_feed.py --assets C:\\lw-test\\artifacts --version v9.9.9

It writes the feeds with each file's size and SHA-256 into --out (default
test-feed next to the assets) and serves them on http://127.0.0.1:8765 until you
press Ctrl+C. Start the launcher from a console that points it there:

    set LIVINGWORLD_UPDATE_BASE=http://127.0.0.1:8765
    LivingWorld.exe

--launcher-version 1.0.1 publishes the same launcher zip under a higher version, to test
the launcher self-update without a second build (the restarted launcher still reports
its real version, so it offers the update again; just say No).

--corrupt-patch flips one byte of the served patch AFTER its checksum is written,
to check that a damaged download is refused. Running the script again rebuilds
both feeds from what is in --assets (for example a launcher built with a higher
version, to test the launcher self-update).
"""

import argparse
import functools
import hashlib
import http.server
import json
import re
import shutil
from datetime import datetime, timezone
from pathlib import Path


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def place(src, out, rel, base):
    dst = out / rel
    dst.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, dst)
    return {"name": src.name, "size": dst.stat().st_size, "sha256": sha256(dst),
            "browser_download_url": f"{base}/{rel.as_posix()}"}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--assets", required=True, type=Path)
    ap.add_argument("--version", default="v9.9.9", help="server version tag, like v9.9.9")
    ap.add_argument("--out", type=Path)
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--notes", default="Test release")
    ap.add_argument("--corrupt-patch", action="store_true")
    ap.add_argument("--launcher-version", help="publish the launcher under this version instead of launcher-version.txt")
    ap.add_argument("--no-serve", action="store_true")
    a = ap.parse_args()

    if not re.fullmatch(r"v\d+\.\d+\.\d+", a.version):
        ap.error("--version must look like v1.2.3")
    assets = a.assets.resolve()
    if not assets.is_dir():
        ap.error(f"assets folder not found: {assets}")
    known = ["L2J-Offline-Patch.zip", "L2J-Offline-OneClick.zip", "LivingWorld-launcher.zip"]
    if not any((assets / n).exists() for n in known):
        nested = sorted(str(p.relative_to(assets)) for n in known for p in assets.rglob(n))
        hint = f" Found them one level deeper: {', '.join(nested)}. Move them up." if nested else ""
        ap.error(f"no build files directly in {assets} (expected {', '.join(known)}).{hint}")
    if (assets / "LivingWorld-launcher.zip").exists():
        for n in ("LivingWorld.exe", "launcher-version.txt"):
            if not (assets / n).exists():
                ap.error(f"{n} is missing next to LivingWorld-launcher.zip")
    out = (a.out or assets.parent / "test-feed").resolve()
    if out == assets:
        ap.error("--out must not be the assets folder")
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    base = f"http://127.0.0.1:{a.port}"
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    def release(tag, name, assets_list):
        return {"tag_name": tag, "name": name, "body": a.notes, "draft": False, "prerelease": False,
                "published_at": now, "assets": assets_list}

    launcher = None
    if (assets / "LivingWorld-launcher.zip").exists():
        version = a.launcher_version or (assets / "launcher-version.txt").read_text().strip()
        folder = place(assets / "LivingWorld-launcher.zip", out, Path("launcher", version, "LivingWorld-launcher.zip"), base)
        bridge = place(assets / "LivingWorld.exe", out, Path("launcher", version, "LivingWorld.exe"), base)
        as_feed = lambda x: {"name": x["name"], "size": x["size"], "sha256": x["sha256"], "url": x["browser_download_url"]}
        launcher = {"version": version, "published_at": now, "notes": a.notes,
                    "folder": as_feed(folder), "bridge": as_feed(bridge)}
        (out / "launcher.json").write_text(json.dumps(launcher, indent=2))
        print(f"launcher.json: launcher {version}")

    releases = []
    full_assets = []
    if (assets / "L2J-Offline-OneClick.zip").exists():
        full_assets.append(place(assets / "L2J-Offline-OneClick.zip", out, Path("releases", a.version, "L2J-Offline-OneClick.zip"), base))
    if launcher:
        b = launcher["bridge"]
        full_assets.append({"name": "LivingWorld.exe", "size": b["size"], "sha256": b["sha256"], "browser_download_url": b["url"]})
    if full_assets:
        releases.append(release(a.version, a.version, full_assets))
    if (assets / "L2J-Offline-Patch.zip").exists():
        rel = Path("releases", f"{a.version}-patch", "L2J-Offline-Patch.zip")
        patch = place(assets / "L2J-Offline-Patch.zip", out, rel, base)
        releases.append(release(f"{a.version}-patch", f"{a.version} patch", [patch]))
        if a.corrupt_patch:
            served = out / rel
            data = bytearray(served.read_bytes())
            data[len(data) // 2] ^= 0xFF
            served.write_bytes(bytes(data))
            print("patch corrupted on purpose: the launcher must refuse it")
    (out / "releases.json").write_text(json.dumps(releases, indent=2))
    print(f"releases.json: {', '.join(r['tag_name'] for r in releases) or 'empty'}")

    if a.no_serve:
        return
    print(f"\nServing {out} on {base}  (Ctrl+C to stop)")
    print(f"Start the launcher with:  set LIVINGWORLD_UPDATE_BASE={base}")
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(out))
    with http.server.ThreadingHTTPServer(("127.0.0.1", a.port), handler) as server:
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
