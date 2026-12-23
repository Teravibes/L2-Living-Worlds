#!/usr/bin/env bash
# Builds the Linux download pack from the Windows full pack, so the server itself is built once.
#
# The Windows pack (L2J-Offline-OneClick.zip from build-pack.ps1) already holds everything that does
# not depend on the operating system: the server jars, the datapack, configs, modules, the config
# editor and the optional brain. This script swaps the Windows-only parts for Linux ones:
#   jre/                  the Windows JDK          -> a Linux x64 JDK 25 (--jdk, a full JDK with javac)
#   mariadb/              the Windows MariaDB zip  -> the portable MariaDB for Linux (glibc bintar)
#   LivingWorldLauncher/  LivingWorld.exe (WPF)    -> the Linux launcher (dist/launcher-linux, Avalonia)
# and writes L2J-Offline-OneClick-Linux.tar.gz (a tar keeps the file modes, so the programs stay
# executable). The patch zip is the same for both systems and is not touched here.
#
# The Linux launcher has its own version (<Version> in LivingWorld.Linux.csproj) and its own feed
# (launcher-linux.json). --build-launcher compiles a new one and writes LivingWorld-launcher-linux.zip
# and launcher-linux-version.txt for publish-release.sh; without it the published launcher is reused.
#
# Needs: bash, tar, unzip, zip, curl, jq, sha256sum, and the .NET 8 SDK for --build-launcher.
# Usage:
#   build-linux-pack.sh --windows-pack L2J-Offline-OneClick.zip --jdk "$JAVA_HOME" [--out DIR]
#                       [--build-launcher] [--mariadb-version 11.4.5] [--mariadb-tar FILE]
#                       [--launcher-feed URL] [--skip-launcher] [--launcher-only]

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DIST_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
LINUX_APP="$DIST_DIR/launcher-linux"
CSPROJ="$LINUX_APP/LivingWorld.Linux.csproj"

WINDOWS_PACK=""
JDK_HOME="${JAVA_HOME:-}"
OUT_DIR="$(pwd)"
MARIADB_VERSION="11.4.5"   # keep in step with build-pack.ps1
MARIADB_TAR=""
MARIADB_URL=""
LAUNCHER_FEED="https://updates.l2livingworlds.space/launcher-linux.json"
BUILD_LAUNCHER=0
SKIP_LAUNCHER=0
LAUNCHER_ONLY=0

info() { echo "[build] $*"; }
ok()   { echo "[ ok  ] $*"; }
die()  { echo "[fail ] $*" >&2; exit 1; }

while [ $# -gt 0 ]; do
  case "$1" in
    --windows-pack)    WINDOWS_PACK="$2"; shift 2 ;;
    --jdk)             JDK_HOME="$2"; shift 2 ;;
    --out)             OUT_DIR="$2"; shift 2 ;;
    --mariadb-version) MARIADB_VERSION="$2"; shift 2 ;;
    --mariadb-tar)     MARIADB_TAR="$2"; shift 2 ;;
    --mariadb-url)     MARIADB_URL="$2"; shift 2 ;;
    --launcher-feed)   LAUNCHER_FEED="$2"; shift 2 ;;
    --build-launcher)  BUILD_LAUNCHER=1; shift ;;
    --skip-launcher)   SKIP_LAUNCHER=1; shift ;;
    --launcher-only)   LAUNCHER_ONLY=1; BUILD_LAUNCHER=1; shift ;;
    *) die "unknown option: $1" ;;
  esac
done

mkdir -p "$OUT_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"
STAGING="$(mktemp -d)"
trap 'rm -rf "$STAGING"' EXIT

# ---- the Linux launcher ------------------------------------------------------
rm -f "$OUT_DIR/LivingWorld-launcher-linux.zip" "$OUT_DIR/launcher-linux-version.txt"
LAUNCHER_DIR=""
if [ "$BUILD_LAUNCHER" = 1 ]; then
  command -v dotnet >/dev/null || die "--build-launcher needs the .NET 8 SDK on PATH."
  LAUNCHER_VERSION="$(sed -n 's:.*<Version>\([^<]*\)</Version>.*:\1:p' "$CSPROJ" | head -1 | tr -d '[:space:]')"
  [[ "$LAUNCHER_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "LivingWorld.Linux.csproj <Version> must look like 1.2.3 (got '$LAUNCHER_VERSION')."
  info "compiling the Linux launcher $LAUNCHER_VERSION ..."
  LAUNCHER_DIR="$STAGING/launcher-folder"
  AVALONIA_TELEMETRY_OPTOUT=1 DOTNET_CLI_TELEMETRY_OPTOUT=1 \
    dotnet publish "$CSPROJ" -c Release -o "$LAUNCHER_DIR" >/dev/null || die "the Linux launcher build failed (dotnet publish)."
  [ -f "$LAUNCHER_DIR/LivingWorld" ] || die "the Linux launcher build has no LivingWorld program."
  rm -f "$LAUNCHER_DIR"/*.pdb
  chmod +x "$LAUNCHER_DIR/LivingWorld"
  # zip (not tar) because the launcher updates itself from a zip; zip keeps the execute bits.
  (cd "$LAUNCHER_DIR" && zip -qr -9 "$OUT_DIR/LivingWorld-launcher-linux.zip" .)
  printf '%s' "$LAUNCHER_VERSION" > "$OUT_DIR/launcher-linux-version.txt"
  ok "Linux launcher $LAUNCHER_VERSION: LivingWorld-launcher-linux.zip, launcher-linux-version.txt"
elif [ "$SKIP_LAUNCHER" = 0 ]; then
  info "fetching the published Linux launcher from $LAUNCHER_FEED ..."
  curl -fsSL --max-time 30 "$LAUNCHER_FEED" -o "$STAGING/feed.json" \
    || die "No published Linux launcher at $LAUNCHER_FEED. Build with --build-launcher (first Linux launcher release, or the launcher changed)."
  url="$(jq -r '.folder.url // empty' "$STAGING/feed.json")"
  sha="$(jq -r '.folder.sha256 // empty' "$STAGING/feed.json" | tr 'A-F' 'a-f')"
  [ -n "$url" ] || die "$LAUNCHER_FEED has no folder.url."
  curl -fsSL --max-time 300 "$url" -o "$STAGING/launcher.zip" || die "Could not download the published Linux launcher from $url."
  [ "$(sha256sum "$STAGING/launcher.zip" | cut -d' ' -f1)" = "$sha" ] || die "The published Linux launcher does not match its SHA-256 in $LAUNCHER_FEED."
  LAUNCHER_DIR="$STAGING/launcher-folder"
  mkdir -p "$LAUNCHER_DIR"
  unzip -q "$STAGING/launcher.zip" -d "$LAUNCHER_DIR"
  chmod +x "$LAUNCHER_DIR/LivingWorld"
  ok "using the published Linux launcher $(jq -r .version "$STAGING/feed.json") (checksum OK)"
fi

if [ "$LAUNCHER_ONLY" = 1 ]; then
  ok "launcher only: no pack built."
  exit 0
fi

# ---- 1. the Windows pack -----------------------------------------------------
[ -f "$WINDOWS_PACK" ] || die "--windows-pack: L2J-Offline-OneClick.zip not found ('$WINDOWS_PACK')."
[ -x "$JDK_HOME/bin/java" ] && [ -x "$JDK_HOME/bin/javac" ] \
  || die "--jdk must be a full Linux JDK 25 (bin/java and bin/javac); got '$JDK_HOME'."
"$JDK_HOME/bin/java" -version 2>&1 | grep -q 'version "25' || die "--jdk is not Java 25."

PACK="$STAGING/pack"
mkdir -p "$PACK"
info "unpacking the Windows pack ..."
# The Windows pack is zipped on Windows with backslash path separators. unzip turns them into folders but
# exits with 1 ("warnings only") for it, which set -e would treat as a failure. 2 and up are real errors.
unzip_rc=0
unzip -q "$WINDOWS_PACK" -d "$PACK" || unzip_rc=$?
[ "$unzip_rc" -le 1 ] || die "could not unpack the Windows pack (unzip exit code $unzip_rc)."
[ -f "$PACK/libs/GameServer.jar" ] || die "the Windows pack has no libs/GameServer.jar."
[ -f "$PACK/launcher/launcher.ini" ] || die "the Windows pack has no launcher/launcher.ini."

info "removing the Windows-only parts ..."
rm -rf "$PACK/jre" "$PACK/mariadb" "$PACK/LivingWorldLauncher"
rm -f "$PACK"/*.bat "$PACK"/*.exe "$PACK/launcher"/*.bat "$PACK/launcher"/*.ps1 "$PACK/brain/setup_brain.bat"
rm -f "$PACK/launcher/publish-release.sh" "$PACK/launcher/build-linux-pack.sh"
rm -rf "$PACK/launcher-linux"

# ---- 2. Linux JDK 25 ---------------------------------------------------------
info "copying the Linux JDK into jre/ ..."
cp -a "$JDK_HOME" "$PACK/jre"
rm -rf "$PACK/jre/lib/src.zip" "$PACK/jre/demo" "$PACK/jre/man"
[ -x "$PACK/jre/bin/java" ] || die "JDK copy failed: jre/bin/java missing."
ok "JDK bundled"

# ---- 3. portable MariaDB for Linux -------------------------------------------
if [ -z "$MARIADB_TAR" ]; then
  [ -n "$MARIADB_URL" ] || MARIADB_URL="https://archive.mariadb.org/mariadb-$MARIADB_VERSION/bintar-linux-systemd-x86_64/mariadb-$MARIADB_VERSION-linux-systemd-x86_64.tar.gz"
  MARIADB_TAR="$STAGING/mariadb.tar.gz"
  info "downloading MariaDB $MARIADB_VERSION for Linux ..."
  curl -fSL --retry 3 --max-time 900 "$MARIADB_URL" -o "$MARIADB_TAR" \
    || die "MariaDB download failed from $MARIADB_URL. Download it by hand and pass --mariadb-tar."
fi
[ -f "$MARIADB_TAR" ] || die "MariaDB tarball not found at $MARIADB_TAR."
mkdir -p "$STAGING/md" "$PACK/mariadb"
tar -xzf "$MARIADB_TAR" -C "$STAGING/md"
inner="$(find "$STAGING/md" -mindepth 1 -maxdepth 1 -type d | head -1)"
[ -n "$inner" ] || die "unexpected MariaDB tarball layout (no inner folder)."
cp -a "$inner/." "$PACK/mariadb/"
# Test suites, headers, manuals and static libraries are not needed to run the database.
rm -rf "$PACK/mariadb/mysql-test" "$PACK/mariadb/mariadb-test" "$PACK/mariadb/sql-bench" \
       "$PACK/mariadb/include" "$PACK/mariadb/man" "$PACK/mariadb/docs"
find "$PACK/mariadb/lib" -maxdepth 1 -name '*.a' -delete 2>/dev/null || true
[ -x "$PACK/mariadb/bin/mariadbd" ] || die "the MariaDB bundle has no bin/mariadbd."
[ -f "$PACK/mariadb/scripts/mariadb-install-db" ] || die "the MariaDB bundle has no scripts/mariadb-install-db."
ok "MariaDB bundled ($(basename "$inner"))"

# ---- 4. wire the pack to the bundled engine -----------------------------------
sed -i -e 's:^MysqlBin=.*:MysqlBin=mariadb/bin:' -e 's:^DataDir=.*:DataDir=mariadb/data:' "$PACK/launcher/launcher.ini"
sed -i 's/\r$//' "$PACK/launcher/launcher.ini"
rm -f "$PACK/launcher/.db_installed"

# ---- 5. the launcher ------------------------------------------------------------
if [ -n "$LAUNCHER_DIR" ]; then
  cp -a "$LAUNCHER_DIR" "$PACK/LivingWorldLauncher"
  ok "launcher placed at LivingWorldLauncher/LivingWorld"
else
  info "--skip-launcher: this pack has no launcher (local test build only)."
fi

# A start script at the top, for players who look there first.
cat > "$PACK/Start-LivingWorld.sh" <<'EOF'
#!/bin/sh
# Starts the Living World launcher. The launcher offers a desktop and menu shortcut on its first start.
cd "$(dirname "$0")" && exec ./LivingWorldLauncher/LivingWorld "$@"
EOF

# Every shell script and program in the pack must be executable after unpacking.
find "$PACK" -type f -name '*.sh' -exec chmod +x {} +
chmod +x "$PACK"/jre/bin/* "$PACK"/mariadb/bin/* "$PACK"/mariadb/scripts/* 2>/dev/null || true

# ---- 6. tar it ----------------------------------------------------------------
OUT_TAR="$OUT_DIR/L2J-Offline-OneClick-Linux.tar.gz"
rm -f "$OUT_TAR"
info "compressing the Linux pack (large, please wait) ..."
# One top folder, so unpacking in Downloads does not spill files everywhere.
mv "$PACK" "$STAGING/LivingWorld"
tar -C "$STAGING" -czf "$OUT_TAR" LivingWorld
ok "DONE -> $OUT_TAR ($(du -m "$OUT_TAR" | cut -f1) MB)"
