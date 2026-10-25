#!/usr/bin/env bash
# Publishes a built pack to the update CDN (a Cloudflare R2 bucket) and updates releases.json,
# the feed the launcher (Updater.cs) and update.ps1 read. releases.json uses the same shape as
# GitHub's /releases API (tag_name, name, body, published_at, assets[].browser_download_url), so
# the launcher's parsing is unchanged. Optionally announces the release on Discord.
#
# Run by the publish job in .github/workflows/build-oneclick-pack.yml. Needs bash, jq, curl and
# the aws CLI. Inputs come from the environment:
#   VERSION                 release tag, e.g. v0.2.8 (the patch is published as v0.2.8-patch)
#   NOTES                   release notes (markdown); literal \n also starts a new line
#   ASSET_DIR               folder holding L2J-Offline-OneClick.zip, LivingWorld.exe and/or L2J-Offline-Patch.zip
#   R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY, R2_BUCKET
#   UPDATES_BASE_URL        public URL of the bucket, e.g. https://updates.l2livingworlds.space
#   DISCORD_RELEASE_WEBHOOK optional; no webhook, no announcement

set -euo pipefail

: "${VERSION:?}" "${ASSET_DIR:?}" "${R2_ACCOUNT_ID:?}" "${R2_ACCESS_KEY_ID:?}" "${R2_SECRET_ACCESS_KEY:?}" "${R2_BUCKET:?}" "${UPDATES_BASE_URL:?}"
NOTES="${NOTES:-}"
# Gitea dispatch text fields are single-line. Decode only the documented line
# separators, not arbitrary escapes or shell expressions from release notes.
NOTES="${NOTES//\\r\\n/$'\n'}"
NOTES="${NOTES//\\n/$'\n'}"
BASE_URL="${UPDATES_BASE_URL%/}"

if ! [[ "$VERSION" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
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

# Uploads one file under releases/<tag>/ and prints its asset object.
upload() {
  local tag="$1" file="$2" name
  name="$(basename "$file")"
  s3 cp "$file" "s3://$R2_BUCKET/releases/$tag/$name" --only-show-errors \
    --cache-control "public, max-age=31536000, immutable" >&2
  jq -n --arg name "$name" --argjson size "$(stat -c %s "$file")" \
    --arg url "$BASE_URL/releases/$tag/$name" \
    '{name: $name, size: $size, browser_download_url: $url}'
}

# Builds a release object from asset objects on stdin.
release() {
  jq -s --arg tag "$1" --arg name "$2" --arg body "$3" --arg now "$NOW" \
    '{tag_name: $tag, name: $name, body: $body, draft: false, prerelease: false, published_at: $now, assets: .}'
}

new_releases=()

full_assets=()
for f in L2J-Offline-OneClick.zip LivingWorld.exe; do
  if [ -f "$ASSET_DIR/$f" ]; then full_assets+=("$ASSET_DIR/$f"); fi
done
if [ ${#full_assets[@]} -gt 0 ]; then
  echo "Uploading $VERSION: ${full_assets[*]##*/}"
  for f in "${full_assets[@]}"; do upload "$VERSION" "$f"; done \
    | release "$VERSION" "$VERSION" "$NOTES" > "$WORK/full.json"
  new_releases+=("$WORK/full.json")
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

links=$(jq -r '.assets[] | "[\(.name)](\(.browser_download_url)) (\((.size / 1048576 * 10 | floor) / 10) MB)"' "${new_releases[@]}")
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
