#!/usr/bin/env bash
# Publishes a build to the update CDN (a Cloudflare R2 bucket). Two feeds:
#   releases.json  server releases, read by the launcher's updater (Updater.cs). Same shape as GitHub's
#                  /releases API (tag_name, name, body, published_at, assets[].browser_download_url),
#                  plus assets[].sha256, which the launcher checks before applying anything.
#   launcher.json  the current launcher release (LauncherSelfUpdate.cs): its version and the
#                  LivingWorldLauncher folder zip and bridge exe, each with size and sha256.
#   launcher-linux.json  the same for the Linux launcher (dist/launcher-linux): version and folder zip.
# Optionally announces the release on Discord.
#
# Run by the publish job in .github/workflows/build-oneclick-pack.yml. Needs bash, jq, curl and
# the aws CLI. Inputs come from the environment:
#   VERSION                 server release tag, e.g. v0.2.8 (the patch is published as v0.2.8-patch).
#                           May be empty when only a launcher release is published.
#   NOTES                   release notes (markdown); literal \n also starts a new line
#   ASSET_DIR               folder holding L2J-Offline-OneClick.zip and/or L2J-Offline-Patch.zip, and for a
#                           launcher release LivingWorld-launcher.zip, LivingWorld.exe (bridge) and
#                           launcher-version.txt. Linux: L2J-Offline-OneClick-Linux.tar.gz, and for a
#                           Linux launcher release LivingWorld-launcher-linux.zip and launcher-linux-version.txt
#   R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY, R2_BUCKET
#   UPDATES_BASE_URL        public URL of the bucket, e.g. https://updates.l2livingworlds.space
#   DISCORD_RELEASE_WEBHOOK optional; no webhook, no announcement

set -euo pipefail

: "${ASSET_DIR:?}" "${R2_ACCOUNT_ID:?}" "${R2_ACCESS_KEY_ID:?}" "${R2_SECRET_ACCESS_KEY:?}" "${R2_BUCKET:?}" "${UPDATES_BASE_URL:?}"
NOTES="${NOTES:-}"
# Gitea dispatch text fields are single-line. Decode only the documented line
# separators, not arbitrary escapes or shell expressions from release notes.
NOTES="${NOTES//\\r\\n/$'\n'}"
NOTES="${NOTES//\\n/$'\n'}"
BASE_URL="${UPDATES_BASE_URL%/}"

VERSION="${VERSION:-}"
if [ -n "$VERSION" ] && ! [[ "$VERSION" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "VERSION must look like v1.2.3 (got '$VERSION')." >&2
  exit 1
fi

export AWS_ACCESS_KEY_ID="$R2_ACCESS_KEY_ID" AWS_SECRET_ACCESS_KEY="$R2_SECRET_ACCESS_KEY" AWS_DEFAULT_REGION=auto
# R2 does not accept the default checksum headers newer aws CLI versions send.
export AWS_REQUEST_CHECKSUM_CALCULATION=WHEN_REQUIRED AWS_RESPONSE_CHECKSUM_VALIDATION=WHEN_REQUIRED
s3() { aws s3 --endpoint-url "https://$R2_ACCOUNT_ID.r2.cloudflarestorage.com" "$@"; }

NOW="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# Uploads one file under <prefix>/<tag>/ and prints its asset object with size and SHA-256.
upload() {
  local tag="$1" file="$2" prefix="${3:-releases}" name
  name="$(basename "$file")"
  s3 cp "$file" "s3://$R2_BUCKET/$prefix/$tag/$name" --only-show-errors \
    --cache-control "public, max-age=31536000, immutable" >&2
  jq -n --arg name "$name" --argjson size "$(stat -c %s "$file")" \
    --arg sha "$(sha256sum "$file" | cut -d' ' -f1)" \
    --arg url "$BASE_URL/$prefix/$tag/$name" \
    '{name: $name, size: $size, sha256: $sha, browser_download_url: $url}'
}

# ---- launcher release (launcher.json) ------------------------------------------
# A launcher version is immutable: one version is one set of bytes, reused by every server release
# until the next launcher release. Publishing a version that is already out is refused.
if ! s3 cp "s3://$R2_BUCKET/launcher.json" "$WORK/launcher-current.json" --only-show-errors 2>/dev/null; then
  echo "{}" > "$WORK/launcher-current.json"
fi
if [ -f "$ASSET_DIR/LivingWorld-launcher.zip" ]; then
  for f in LivingWorld.exe launcher-version.txt; do
    if [ ! -f "$ASSET_DIR/$f" ]; then echo "Launcher release is missing $f." >&2; exit 1; fi
  done
  LAUNCHER_VERSION="$(tr -d '[:space:]' < "$ASSET_DIR/launcher-version.txt")"
  if ! [[ "$LAUNCHER_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "launcher-version.txt must hold a version like 1.2.3 (got '$LAUNCHER_VERSION')." >&2
    exit 1
  fi
  if [ "$(jq -r '.version // ""' "$WORK/launcher-current.json")" = "$LAUNCHER_VERSION" ]; then
    echo "Launcher $LAUNCHER_VERSION is already published. Bump <Version> in LivingWorld.csproj for a new launcher release." >&2
    exit 1
  fi
  echo "Uploading launcher $LAUNCHER_VERSION"
  folder="$(upload "$LAUNCHER_VERSION" "$ASSET_DIR/LivingWorld-launcher.zip" launcher)"
  bridge="$(upload "$LAUNCHER_VERSION" "$ASSET_DIR/LivingWorld.exe" launcher)"
  jq -n --arg v "$LAUNCHER_VERSION" --arg now "$NOW" --arg notes "$NOTES" \
    --argjson folder "$folder" --argjson bridge "$bridge" '
    def asset: {name, size, sha256, url: .browser_download_url};
    {version: $v, published_at: $now, notes: $notes, folder: ($folder | asset), bridge: ($bridge | asset)}' \
    > "$WORK/launcher.json"
  s3 cp "$WORK/launcher.json" "s3://$R2_BUCKET/launcher.json" --only-show-errors \
    --content-type application/json --cache-control "no-cache"
  cp "$WORK/launcher.json" "$WORK/launcher-current.json"
  echo "launcher.json updated: $BASE_URL/launcher.json"
fi

# ---- Linux launcher release (launcher-linux.json) --------------------------------
# Built together with the Windows launcher. Its version is separate (LivingWorld.Linux.csproj): when it was
# not bumped, the published Linux launcher simply stays, so a Windows-only launcher fix does not block.
if [ -f "$ASSET_DIR/LivingWorld-launcher-linux.zip" ]; then
  if [ ! -f "$ASSET_DIR/launcher-linux-version.txt" ]; then echo "Linux launcher release is missing launcher-linux-version.txt." >&2; exit 1; fi
  LINUX_LAUNCHER_VERSION="$(tr -d '[:space:]' < "$ASSET_DIR/launcher-linux-version.txt")"
  if ! [[ "$LINUX_LAUNCHER_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "launcher-linux-version.txt must hold a version like 1.2.3 (got '$LINUX_LAUNCHER_VERSION')." >&2
    exit 1
  fi
  if ! s3 cp "s3://$R2_BUCKET/launcher-linux.json" "$WORK/launcher-linux-current.json" --only-show-errors 2>/dev/null; then
    echo "{}" > "$WORK/launcher-linux-current.json"
  fi
  if [ "$(jq -r '.version // ""' "$WORK/launcher-linux-current.json")" = "$LINUX_LAUNCHER_VERSION" ]; then
    echo "Linux launcher $LINUX_LAUNCHER_VERSION is already published; keeping it. Bump <Version> in LivingWorld.Linux.csproj to release a new one."
  else
    echo "Uploading Linux launcher $LINUX_LAUNCHER_VERSION"
    linux_folder="$(upload "$LINUX_LAUNCHER_VERSION" "$ASSET_DIR/LivingWorld-launcher-linux.zip" launcher-linux)"
    jq -n --arg v "$LINUX_LAUNCHER_VERSION" --arg now "$NOW" --arg notes "$NOTES" --argjson folder "$linux_folder" '
      {version: $v, published_at: $now, notes: $notes,
       folder: ($folder | {name, size, sha256, url: .browser_download_url})}' > "$WORK/launcher-linux.json"
    s3 cp "$WORK/launcher-linux.json" "s3://$R2_BUCKET/launcher-linux.json" --only-show-errors \
      --content-type application/json --cache-control "no-cache"
    echo "launcher-linux.json updated: $BASE_URL/launcher-linux.json"
  fi
fi

if [ -z "$VERSION" ]; then
  if [ -f "$ASSET_DIR/L2J-Offline-OneClick.zip" ] || [ -f "$ASSET_DIR/L2J-Offline-OneClick-Linux.tar.gz" ] || [ -f "$ASSET_DIR/L2J-Offline-Patch.zip" ]; then
    echo "A server build needs VERSION to publish." >&2
    exit 1
  fi
  if [ -f "$ASSET_DIR/LivingWorld-launcher.zip" ] || [ -f "$ASSET_DIR/LivingWorld-launcher-linux.zip" ]; then
    echo "Launcher release published; no server release (no VERSION)."
    exit 0
  fi
  echo "Nothing to publish: no VERSION and no launcher build." >&2
  exit 1
fi

# Builds a release object from asset objects on stdin.
release() {
  jq -s --arg tag "$1" --arg name "$2" --arg body "$3" --arg now "$NOW" \
    '{tag_name: $tag, name: $name, body: $body, draft: false, prerelease: false, published_at: $now, assets: .}'
}

new_releases=()

# Launchers from before the folder layout only know how to swap a LivingWorld.exe asset on the plain vX.Y.Z
# release. Point that asset at the current launcher's bridge exe (no re-upload, same bytes), so an old install
# moves itself to the folder launcher. It is added to every server release, patch-only ones included.
bridge_asset() {
  jq '.bridge // empty | {name: "LivingWorld.exe", size, sha256, browser_download_url: .url}' "$WORK/launcher-current.json"
}

full_body="$NOTES"
if [ -z "$NOTES" ] && [ ! -f "$ASSET_DIR/L2J-Offline-OneClick.zip" ] && [ ! -f "$ASSET_DIR/L2J-Offline-OneClick-Linux.tar.gz" ]; then
  full_body="Patch overlay for existing installs of $VERSION and earlier."
fi
if [ -f "$ASSET_DIR/L2J-Offline-OneClick.zip" ] || [ -f "$ASSET_DIR/L2J-Offline-OneClick-Linux.tar.gz" ] || [ -f "$ASSET_DIR/L2J-Offline-Patch.zip" ]; then
  echo "Uploading $VERSION: $( [ -f "$ASSET_DIR/L2J-Offline-OneClick.zip" ] && echo L2J-Offline-OneClick.zip ) $( [ -f "$ASSET_DIR/L2J-Offline-OneClick-Linux.tar.gz" ] && echo L2J-Offline-OneClick-Linux.tar.gz ) (+ bridge link)"
  {
    if [ -f "$ASSET_DIR/L2J-Offline-OneClick.zip" ]; then upload "$VERSION" "$ASSET_DIR/L2J-Offline-OneClick.zip"; fi
    # The Linux full pack sits on the same release. The launchers only ever read .zip assets for
    # patches, so a .tar.gz here is only a download link.
    if [ -f "$ASSET_DIR/L2J-Offline-OneClick-Linux.tar.gz" ]; then upload "$VERSION" "$ASSET_DIR/L2J-Offline-OneClick-Linux.tar.gz"; fi
    bridge_asset
  } | release "$VERSION" "$VERSION" "$full_body" > "$WORK/full.json"
  if [ "$(jq '.assets | length' "$WORK/full.json")" -gt 0 ]; then new_releases+=("$WORK/full.json"); fi
fi

if [ -f "$ASSET_DIR/L2J-Offline-Patch.zip" ]; then
  echo "Uploading $VERSION-patch: L2J-Offline-Patch.zip"
  # The launcher news panel shows a patch release only when its version has no full release, so a
  # patch-only update carries the release notes; with no notes it gets the generic line.
  patch_body="Patch overlay for existing installs of $VERSION and earlier."
  if [ -n "$NOTES" ]; then patch_body="$NOTES"; fi
  upload "$VERSION-patch" "$ASSET_DIR/L2J-Offline-Patch.zip" \
    | release "$VERSION-patch" "$VERSION patch" "$patch_body" > "$WORK/patch.json"
  new_releases+=("$WORK/patch.json")
fi

if [ ${#new_releases[@]} -eq 0 ]; then
  echo "No build files found in $ASSET_DIR - nothing to publish." >&2
  exit 1
fi

# Merge into the existing feed: a re-published tag keeps its date and any assets it already had unless replaced.
if ! s3 cp "s3://$R2_BUCKET/releases.json" "$WORK/current.json" --only-show-errors 2>/dev/null; then
  echo "[]" > "$WORK/current.json"
fi
jq -s '
  (.[0]) as $current | (.[1:]) as $new
  | reduce $new[] as $rel ($current;
      ( map(select(.tag_name == $rel.tag_name)) | first ) as $old
      | map(select(.tag_name != $rel.tag_name))
      + [ $rel + { published_at: ($old.published_at // $rel.published_at),
                   assets: ( (($old.assets // []) | map(select(.name as $n | ($rel.assets | map(.name) | index($n)) == null)))
                             + $rel.assets ) } ])
  | sort_by(.published_at) | reverse
' "$WORK/current.json" "${new_releases[@]}" > "$WORK/releases.json"

s3 cp "$WORK/releases.json" "s3://$R2_BUCKET/releases.json" --only-show-errors \
  --content-type application/json --cache-control "no-cache"
echo "releases.json updated: $BASE_URL/releases.json"

# ---- Discord announcement ----------------------------------------------------
if [ -z "${DISCORD_RELEASE_WEBHOOK:-}" ]; then
  echo "DISCORD_RELEASE_WEBHOOK is not set - skipping the announcement."
  exit 0
fi

links=$(jq -r '.assets[] | select(.name != "LivingWorld.exe") | "[\(.name)](\(.browser_download_url)) (\((.size / 1048576 * 10 | floor) / 10) MB)"' "${new_releases[@]}")
payload=$(jq -n --arg title "L2 Living Worlds $VERSION" --arg notes "$NOTES" --arg links "$links" '{
  username: "L2 Living Worlds",
  embeds: [{
    title: $title,
    description: ((if $notes == "" then "" else ($notes | .[0:3500]) + "\n\n" end)
                  + "**Downloads**\n" + $links
                  + "\n\nAlready installed? Run the update check in the launcher to get the patch."),
    color: 5763719
  }]
}')
curl -sS --fail -H "Content-Type: application/json" -X POST -d "$payload" "$DISCORD_RELEASE_WEBHOOK"
echo "Announced on Discord."
