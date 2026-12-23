"""Run publish-release.sh against a fake aws CLI and check the two release feeds.

No network and no credentials: the fake `aws s3 cp` copies files in and out of a
temporary folder that stands in for the R2 bucket. Needs bash, jq and sha256sum.
"""

import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
PUBLISHER = ROOT / "dist/launcher/publish-release.sh"

FAKE_AWS = """#!/bin/bash
# aws s3 --endpoint-url URL cp SRC DST [options]
shift 3
[ "$1" = cp ] || exit 1
src="$2"; dst="$3"
map() { echo "$FAKE_BUCKET/${1#s3://*/}"; }
if [[ "$src" == s3://* ]]; then
  f="$(map "$src")"; [ -f "$f" ] || exit 1; cp "$f" "$dst"
else
  f="$(map "$dst")"; mkdir -p "$(dirname "$f")"; cp "$src" "$f"
fi
"""


@unittest.skipUnless(shutil.which("bash") and shutil.which("jq") and shutil.which("sha256sum"),
                     "needs bash, jq and sha256sum")
class PublishReleaseTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.bucket = self.tmp / "bucket"
        self.assets = self.tmp / "assets"
        bin_dir = self.tmp / "bin"
        for d in (self.bucket, self.assets, bin_dir):
            d.mkdir()
        aws = bin_dir / "aws"
        aws.write_text(FAKE_AWS)
        aws.chmod(aws.stat().st_mode | stat.S_IEXEC)
        self.env = dict(os.environ, PATH=f"{bin_dir}{os.pathsep}{os.environ['PATH']}",
                        FAKE_BUCKET=str(self.bucket), ASSET_DIR=str(self.assets),
                        R2_ACCOUNT_ID="x", R2_ACCESS_KEY_ID="x", R2_SECRET_ACCESS_KEY="x",
                        R2_BUCKET="bucket", UPDATES_BASE_URL="https://cdn.example", NOTES="")
        self.env.pop("DISCORD_RELEASE_WEBHOOK", None)

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def put(self, name, text):
        (self.assets / name).write_text(text)

    def clear_assets(self):
        for f in self.assets.iterdir():
            f.unlink()

    def publish(self, version, check=True):
        env = dict(self.env, VERSION=version)
        return subprocess.run(["bash", str(PUBLISHER)], env=env, capture_output=True, text=True, check=check)

    def feed(self, name):
        return json.loads((self.bucket / name).read_text())

    def test_launcher_and_server_release(self):
        self.put("LivingWorld-launcher.zip", "folder")
        self.put("LivingWorld.exe", "bridge")
        self.put("launcher-version.txt", "1.0.0")
        self.put("L2J-Offline-OneClick.zip", "full")
        self.put("L2J-Offline-Patch.zip", "patch")
        self.publish("v0.6.0")

        launcher = self.feed("launcher.json")
        self.assertEqual(launcher["version"], "1.0.0")
        self.assertEqual(launcher["folder"]["url"], "https://cdn.example/launcher/1.0.0/LivingWorld-launcher.zip")
        self.assertEqual(len(launcher["folder"]["sha256"]), 64)
        self.assertEqual(launcher["bridge"]["url"], "https://cdn.example/launcher/1.0.0/LivingWorld.exe")

        releases = {r["tag_name"]: r for r in self.feed("releases.json")}
        full = {a["name"]: a for a in releases["v0.6.0"]["assets"]}
        self.assertEqual(set(full), {"L2J-Offline-OneClick.zip", "LivingWorld.exe"})
        # The old launcher's exe swap gets the bridge, linked, not uploaded again.
        self.assertEqual(full["LivingWorld.exe"]["browser_download_url"], launcher["bridge"]["url"])
        for rel in releases.values():
            for asset in rel["assets"]:
                self.assertEqual(len(asset["sha256"]), 64)

    def test_patch_only_release_still_offers_the_bridge(self):
        self.put("LivingWorld-launcher.zip", "folder")
        self.put("LivingWorld.exe", "bridge")
        self.put("launcher-version.txt", "1.0.0")
        self.publish("")
        self.clear_assets()
        self.put("L2J-Offline-Patch.zip", "patch")
        self.publish("v0.6.1")

        releases = {r["tag_name"]: r for r in self.feed("releases.json")}
        self.assertEqual([a["name"] for a in releases["v0.6.1"]["assets"]], ["LivingWorld.exe"])
        self.assertEqual([a["name"] for a in releases["v0.6.1-patch"]["assets"]], ["L2J-Offline-Patch.zip"])

    def test_a_launcher_version_is_published_once(self):
        self.put("LivingWorld-launcher.zip", "folder")
        self.put("LivingWorld.exe", "bridge")
        self.put("launcher-version.txt", "1.0.0")
        self.publish("")
        result = self.publish("", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("already published", result.stderr)

    def test_linux_launcher_and_linux_pack(self):
        self.put("LivingWorld-launcher-linux.zip", "linux folder")
        self.put("launcher-linux-version.txt", "1.0.0")
        self.put("L2J-Offline-OneClick.zip", "full")
        self.put("L2J-Offline-OneClick-Linux.tar.gz", "linux full")
        self.publish("v0.6.2")

        linux = self.feed("launcher-linux.json")
        self.assertEqual(linux["version"], "1.0.0")
        self.assertEqual(linux["folder"]["url"], "https://cdn.example/launcher-linux/1.0.0/LivingWorld-launcher-linux.zip")
        self.assertEqual(len(linux["folder"]["sha256"]), 64)
        self.assertNotIn("bridge", linux)
        self.assertFalse((self.bucket / "launcher.json").exists())

        releases = {r["tag_name"]: r for r in self.feed("releases.json")}
        names = {a["name"] for a in releases["v0.6.2"]["assets"]}
        self.assertEqual(names, {"L2J-Offline-OneClick.zip", "L2J-Offline-OneClick-Linux.tar.gz"})

    def test_an_unchanged_linux_launcher_is_kept(self):
        self.put("LivingWorld-launcher-linux.zip", "linux folder")
        self.put("launcher-linux-version.txt", "1.0.0")
        self.publish("")
        first = self.feed("launcher-linux.json")
        self.put("LivingWorld-launcher-linux.zip", "other bytes")
        result = self.publish("")
        self.assertIn("already published; keeping it", result.stdout)
        self.assertEqual(self.feed("launcher-linux.json"), first)

    def test_server_build_needs_a_version(self):
        self.put("L2J-Offline-Patch.zip", "patch")
        result = self.publish("", check=False)
        self.assertNotEqual(result.returncode, 0)


if __name__ == "__main__":
    unittest.main()
