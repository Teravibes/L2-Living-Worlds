<#
  build-pack.ps1  -  assemble the "install nothing" one-click pack (run on Windows)
  -------------------------------------------------------------------------------
  Produces a single zip a player can unzip on a bare Windows PC and run by
  double-clicking Start-Server.bat - no JDK, no XAMPP, no manual DB install.

  It bundles:
    * the built server (GameServer.jar + LoginServer.jar + full dist)  <- from 'ant'
    * a FULL JDK 25 at  pack\jre\        (full JDK, not a JRE - the server compiles
                                          datapack scripts at runtime and needs javac)
    * a portable MariaDB at  pack\mariadb\
    * the launcher at  pack\LivingWorldLauncher\  (a plain folder: LivingWorld.exe + its DLLs)

  RUN THIS ON your dev/live Windows PC (it needs JDK 25 + Ant to build the jars).
  The resulting zip is what you copy to the clean test VM.

  Usage examples (from dist\launcher\):
    powershell -ExecutionPolicy Bypass -File build-pack.ps1 -Version v0.1.12
    powershell -ExecutionPolicy Bypass -File build-pack.ps1 -Version v0.1.12 -SkipBuild
    powershell -ExecutionPolicy Bypass -File build-pack.ps1 -MariaDbZip C:\dl\mariadb-11.4.5-winx64.zip
    powershell -ExecutionPolicy Bypass -File build-pack.ps1 -Version v0.1.12 -Build patch

  -Build picks what to produce: 'both' (default, full pack plus patch zip),
  'full' (only the full pack) or 'patch' (only the patch zip, which skips the
  JDK and MariaDB bundling and the big compress, so it is much faster).

  Pass -Version <tag> (the tag you publish, e.g. v0.1.12) so the pack records its
  version for the in-app update checker. The build still works without it, but the
  updater will then treat the install as older than any release.

  The launcher has its own version (<Version> in dist\launcher-app\LivingWorld.csproj)
  and its own release. Pass -BuildLauncher only when the launcher code changed (bump
  that version first): it compiles the launcher folder and writes, next to the zips,
  LivingWorld-launcher.zip, launcher-version.txt and the bridge LivingWorld.exe (the
  same launcher as one file, which older installs swap in and which then moves them to
  the folder layout). Without -BuildLauncher a full pack reuses the published launcher
  (launcher.json on the update CDN), byte for byte, after checking its SHA-256.
#>

param(
    [string]$JdkHome    = $env:JAVA_HOME,                     # full JDK 25 to bundle
    [string]$MariaDbZip = '',                                 # local MariaDB winx64 zip (skip download)
    [string]$MariaDbVersion = '11.4.5',                      # used to build the download URL
    [string]$MariaDbUrl = '',                                 # override the download URL entirely
    [string]$OutDir     = '',                                 # where to write the final zip (default: repo root)
    [string]$Version    = '',                                 # release tag stamped into launcher\version.txt (e.g. v0.1.12)
    [switch]$SkipBuild,                                       # reuse an existing build\...zip instead of running ant
    [switch]$SkipLauncherBuild,                               # put no launcher in the full pack (local test builds)
    [switch]$BuildLauncher,                                   # compile a NEW launcher release (see above)
    [string]$LauncherFeed = 'https://updates.l2livingworlds.space/launcher.json',  # published launcher, reused when not building one
    [ValidateSet('both','full','patch')]
    [string]$Build      = 'both'                              # what to produce: full pack, patch zip, or both
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Info($t) { Write-Host "[build] $t" -ForegroundColor Cyan }
function Ok($t)   { Write-Host "[ ok  ] $t" -ForegroundColor Green }
function Die($t)  { Write-Host "[fail ] $t" -ForegroundColor Red; exit 1 }

# Robust recursive copy of a whole directory tree. Copy-Item -Recurse with a
# wildcard source has a long-standing bug on large trees ("Container cannot be
# copied onto existing leaf item"), so use robocopy, which is built for this.
# robocopy exit codes < 8 are success (0=nothing to do, 1=copied, etc.).
function Copy-Tree($src, $dst) {
    New-Item -ItemType Directory -Path $dst -Force | Out-Null
    robocopy $src $dst /E /NFL /NDL /NJH /NJS /NP /R:1 /W:1 | Out-Null
    $code = $LASTEXITCODE
    $global:LASTEXITCODE = 0   # reset so a robocopy "success" code isn't seen as failure later
    if ($code -ge 8) { Die "copy failed (robocopy code $code): $src -> $dst" }
}

# ---- locate folders --------------------------------------------------------
$LauncherDir = Split-Path -Parent $MyInvocation.MyCommand.Path       # ...\dist\launcher
$DistDir     = Split-Path -Parent $LauncherDir                        # ...\dist
$ProjectRoot = Split-Path -Parent $DistDir                            # ...\L2J_Mobius_CT_0_Interlude github
$BuildXml    = Join-Path $ProjectRoot 'build.xml'
if (-not (Test-Path $BuildXml)) { Die "build.xml not found at $BuildXml - run this from dist\launcher\ inside the project." }
if ($OutDir -eq '') { $OutDir = $ProjectRoot }

$wantFull  = $Build -ne 'patch'
$wantPatch = $Build -ne 'full'
$manifestPath = Join-Path $LauncherDir 'patch-manifest.txt'
if ($Build -eq 'patch' -and -not (Test-Path $manifestPath)) { Die "-Build patch needs dist\launcher\patch-manifest.txt, which was not found." }
# Drop an output from an earlier run that this run will not rebuild, so a stale
# zip is never mistaken for (or uploaded as) a fresh one.
if (-not $wantFull)  { Remove-Item -Path (Join-Path $OutDir 'L2J-Offline-OneClick.zip') -Force -ErrorAction SilentlyContinue }
if (-not $wantPatch) { Remove-Item -Path (Join-Path $OutDir 'L2J-Offline-Patch.zip') -Force -ErrorAction SilentlyContinue }
Info "building: $Build"

$Staging  = Join-Path $env:TEMP ("l2pack_" + [DateTime]::Now.ToString('yyyyMMdd_HHmmss'))
$Pack     = Join-Path $Staging 'pack'
New-Item -ItemType Directory -Path $Pack -Force | Out-Null
Info "staging at $Staging"

# ---- 1. validate the JDK (must be a FULL JDK with javac) -------------------
if (-not $JdkHome -or -not (Test-Path $JdkHome)) { Die "JDK not found. Pass -JdkHome or set JAVA_HOME to a JDK 25 install." }
if (-not (Test-Path (Join-Path $JdkHome 'bin\javac.exe'))) {
    Die "'$JdkHome' has no bin\javac.exe - that's a JRE, not a JDK. The server compiles datapack scripts at runtime and needs a full JDK 25."
}
Ok "JDK to bundle: $JdkHome"

# ---- 2. build the server jars (ant) ---------------------------------------
# build.xml sets build="../build", so the zip lands one level ABOVE the project
# folder (at the git-repo root). Check that first, with a fallback for other layouts.
$zipName = 'LivingWorld-server.zip'
# The name before 2026-11-16, so -SkipBuild can still reuse a build made before the rename.
$oldZipName = 'L2J_Mobius_CT_0_Interlude.zip'
$zipCandidates = @(
    (Join-Path (Split-Path -Parent $ProjectRoot) (Join-Path 'build' $zipName)),  # ../build (per build.xml)
    (Join-Path $ProjectRoot (Join-Path 'build' $zipName)),                         # ./build (fallback)
    (Join-Path (Split-Path -Parent $ProjectRoot) (Join-Path 'build' $oldZipName)),
    (Join-Path $ProjectRoot (Join-Path 'build' $oldZipName))
)
function Find-ServerZip { foreach ($c in $zipCandidates) { if (Test-Path $c) { return $c } } return $null }

if ($SkipBuild) {
    $serverZip = Find-ServerZip
    if (-not $serverZip) { Die "-SkipBuild set but no build zip found (looked in: $($zipCandidates -join '; ')). Run without -SkipBuild once." }
    Ok "reusing existing build: $serverZip"
} else {
    $ant = Get-Command ant.bat -ErrorAction SilentlyContinue
    if (-not $ant) { $ant = Get-Command ant -ErrorAction SilentlyContinue }
    if (-not $ant) { Die "Ant not found on PATH. Install Ant (or pass -SkipBuild to reuse an existing build\...zip)." }
    Info "running ant (this compiles the jars) ..."
    Push-Location $ProjectRoot
    try { & $ant.Source } finally { Pop-Location }
    if ($LASTEXITCODE -ne 0) { Die "ant build failed (exit $LASTEXITCODE)." }
    $serverZip = Find-ServerZip
    if (-not $serverZip) { Die "ant finished but no build zip found (looked in: $($zipCandidates -join '; '))." }
    Ok "server built: $serverZip"
}

# ---- 3. lay out the server (the ant zip already = a full dist\) ------------
Info "extracting server into pack ..."
# .NET ZipFile instead of Expand-Archive: Expand-Archive took close to 5 minutes for the server zip on the
# release runner. $Pack is a fresh empty folder, so nothing needs overwriting.
[System.IO.Compression.ZipFile]::ExtractToDirectory($serverZip, $Pack)
if (-not (Test-Path (Join-Path $Pack 'libs\GameServer.jar'))) { Die "extracted pack is missing libs\GameServer.jar - build output unexpected." }
Ok "server staged"

# ---- 4. bundle the full JDK ------------------------------------------------
# Steps 4, 5 and 7 only matter for the full pack: the patch never carries the
# JDK or MariaDB, so a patch-only build skips them.
if ($wantFull) {
    Info "copying JDK into pack\jre (this is the big one) ..."
    Copy-Tree $JdkHome (Join-Path $Pack 'jre')
    if (-not (Test-Path (Join-Path $Pack 'jre\bin\java.exe'))) { Die "JDK copy failed - pack\jre\bin\java.exe missing." }
    Ok "JDK bundled"

    # ---- 5. bundle portable MariaDB -------------------------------------------
    $mdDir = Join-Path $Pack 'mariadb'
    if ($MariaDbZip -eq '') {
        if ($MariaDbUrl -eq '') {
            $MariaDbUrl = "https://archive.mariadb.org/mariadb-$MariaDbVersion/winx64-packages/mariadb-$MariaDbVersion-winx64.zip"
        }
        $MariaDbZip = Join-Path $Staging 'mariadb.zip'
        Info "downloading MariaDB $MariaDbVersion ..."
        try { Invoke-WebRequest -Uri $MariaDbUrl -OutFile $MariaDbZip -UseBasicParsing }
        catch { Die "MariaDB download failed from $MariaDbUrl. Download the winx64 zip manually and re-run with -MariaDbZip <path>." }
    }
    if (-not (Test-Path $MariaDbZip)) { Die "MariaDB zip not found at $MariaDbZip." }
    Info "extracting MariaDB ..."
    $mdTmp = Join-Path $Staging 'md'
    [System.IO.Compression.ZipFile]::ExtractToDirectory($MariaDbZip, $mdTmp)
    # the zip contains a single top folder like mariadb-11.4.5-winx64\ - flatten it into pack\mariadb
    $inner = Get-ChildItem -Path $mdTmp -Directory | Select-Object -First 1
    if (-not $inner) { Die "unexpected MariaDB zip layout (no inner folder)." }
    Copy-Tree $inner.FullName $mdDir
    if (-not (Test-Path (Join-Path $mdDir 'bin\mysqld.exe'))) { Die "MariaDB bundle missing bin\mysqld.exe." }
    Ok "MariaDB bundled ($($inner.Name))"
} else {
    Info "patch only: skipping the JDK and MariaDB bundling."
}

# ---- 6. configure the pack's launcher.ini + Database.ini -------------------
Info "wiring the pack to use the bundled JDK + MariaDB ..."
$iniPath = Join-Path $Pack 'launcher\launcher.ini'
$ini = Get-Content -Raw $iniPath
$ini = $ini -replace '(?m)^MysqlBin=.*$',  'MysqlBin=mariadb\bin'
$ini = $ini -replace '(?m)^DataDir=.*$',   'DataDir=mariadb\data'
Set-Content -Path $iniPath -Value $ini -NoNewline
# point MySqlBinLocation (backup tooling) at the bundled bin; login+game already use root/blank pw.
foreach ($cfg in @('game\config\Database.ini','login\config\Database.ini')) {
    $p = Join-Path $Pack $cfg
    if (Test-Path $p) {
        (Get-Content -Raw $p) -replace '(?m)^MySqlBinLocation\s*=.*$', 'MySqlBinLocation = ../../mariadb/bin/' |
            Set-Content -Path $p -NoNewline
    }
}
# Stamp the release version so the launcher's update checker
# knows what this install is and can compare it against the public releases.
#   - Pass -Version v0.1.15 to stamp a specific tag (overrides whatever is in the tree).
#   - Otherwise keep the baseline version.txt committed under dist\launcher\ (shipped
#     in the pack), so a build without -Version still carries a real version.
#   - Only if neither exists do we fall back to "unknown".
$versionFile = Join-Path $Pack 'launcher\version.txt'
if ($Version -ne '') {
    Set-Content -Path $versionFile -Value $Version -Encoding ASCII -NoNewline
    Ok "stamped version.txt = $Version"
} elseif (Test-Path $versionFile) {
    $existingVersion = (Get-Content -Raw $versionFile).Trim()
    Ok "using version.txt already in the pack = $existingVersion (pass -Version to override)"
} else {
    Set-Content -Path $versionFile -Value 'unknown' -Encoding ASCII -NoNewline
    Info "no -Version and no baseline version.txt; wrote version.txt = unknown."
}

# a first-run marker must NOT be present in a shipped pack (empty DB must install)
Remove-Item -Path (Join-Path $Pack 'launcher\.db_installed') -ErrorAction SilentlyContinue
# Strip the developer files and the script launchers from the shipped pack. Players use the compiled
# launcher only; PowerShell scripts run with -ExecutionPolicy Bypass are what antivirus programs flag.
foreach ($devFile in @('launcher\build-pack.ps1','launcher\build-pack.bat','launcher\publish-release.sh','launcher\build-linux-pack.sh',
                       'launcher\launcher.ps1','launcher\stop.ps1','launcher\update.ps1',
                       'Start-Server.bat','Stop-Server.bat','scripts\Check-Updates.bat','LivingWorld.exe')) {
    Remove-Item -Path (Join-Path $Pack $devFile) -ErrorAction SilentlyContinue
}
Ok "pack configured"

# ---- 6b. bundle the OPTIONAL FPC brain (AI chat) into pack\brain -----------
# The brain is a small local Flask service the game server talks to for
# in-character bot chat. It is OFF by default and needs Python (+ either a local
# Ollama model or a DeepSeek API key), so it is not part of the "installs
# nothing" core - it is bundled here so a tester can turn it on if they want.
# setup_brain.bat loads fpc_brain.py + brain_service\ + knowledge\ from its own folder, so they
# must travel together; the launcher looks for dist\brain\setup_brain.bat.
Info "bundling the optional FPC brain into pack\brain ..."
$brainDst = Join-Path $Pack 'brain'
New-Item -ItemType Directory -Path $brainDst -Force | Out-Null
foreach ($f in @('fpc_brain.py', 'requirements.txt', 'setup_brain.bat', 'setup_brain.sh')) {
    $srcF = Join-Path $ProjectRoot $f
    if (Test-Path $srcF) { Copy-Item $srcF -Destination $brainDst -Force }
}
# fpc_brain.py is only the entry point: the brain's code is the brain_service package next to it.
$serviceSrc = Join-Path $ProjectRoot 'brain_service'
if (-not (Test-Path $serviceSrc)) { Die "brain_service folder not found next to fpc_brain.py: the brain would not start." }
Copy-Tree $serviceSrc (Join-Path $brainDst 'brain_service')
Remove-Item (Join-Path $brainDst 'brain_service\__pycache__') -Recurse -Force -ErrorAction SilentlyContinue
$knowSrc = Join-Path $ProjectRoot 'knowledge'
if (Test-Path $knowSrc) { Copy-Tree $knowSrc (Join-Path $brainDst 'knowledge') }

# A short player-facing readme for the bundled brain.
$brainReadme = @'
# Optional AI chat brain

The bots in this server can hold in-character chat (whisper / say / trade / shout)
through a small local service called the "brain". It is **optional and off by
default** - the server and all the bots work fully without it; this only adds
the talking.

## What you need

`setup_brain.bat` sets everything up for you - it installs Python automatically
if it isn't already present. You just choose how the bots "think":

- **Ollama** - a free local model that runs on your own PC (needs a decent
  GPU/CPU; the setup installs Ollama and downloads a few GB the first time),
- **KoboldCPP** - a free local model you run yourself in KoboldCPP
  (https://github.com/LostRuins/koboldcpp); the setup only asks for its address,
  default http://localhost:5001, or
- **a cloud API** - DeepSeek, OpenAI, Groq, OpenRouter or Mistral (works on any
  PC, needs an API key you paste in).

## Turn it on

1. Double-click **setup_brain.bat** in this folder. It installs Python if needed,
   asks which provider to use, sets everything up, and starts the
   brain on http://127.0.0.1:5000. After this first run it is remembered, so
   double-clicking it again just starts the brain - no more questions. To switch
   provider later, run **setup_brain.bat --reset**.
2. To have the launcher start the brain automatically with the server instead,
   set `StartBrain=true` in `launcher\launcher.ini`.

That's it - once the brain is running, the bots start chatting.

> If Python was just installed for the first time, Windows may need a fresh
> Command Prompt to see it - if the script says so, just double-click
> setup_brain.bat again.
'@
Set-Content -Path (Join-Path $brainDst 'README.md') -Value $brainReadme -Encoding UTF8
Ok "brain bundled (optional; needs Python + a model or API key to run)"

# ---- 6c. bundle the config control panel (visual .ini editor) into pack\tools -----
# The launcher's Config Editor button opens tools\l2admin\index.html in an in-app
# WebView2 window; the WebView2 DLLs ship in LivingWorldLauncher\ next to the exe (see launcher-app),
# so nothing extra is staged here.
$adminSrc = Join-Path $ProjectRoot 'tools\l2admin'
if (Test-Path $adminSrc) {
    Info "bundling the config editor into pack\tools\l2admin ..."
    Copy-Tree $adminSrc (Join-Path $Pack 'tools\l2admin')
    # index.html is the whole editor. Its sources (src\) and build_editor.py are developer files and stay out of the pack.
    Remove-Item (Join-Path $Pack 'tools\l2admin\src') -Recurse -Force -ErrorAction SilentlyContinue
    Remove-Item (Join-Path $Pack 'tools\l2admin\build_editor.py') -Force -ErrorAction SilentlyContinue
    Ok "config editor bundled (opened by the launcher's Config Editor button)"
}

# ---- 6e. (removed) the playstyle validator is a developer tool --------------
# research\validate_playstyles.py is no longer bundled: players do not need it, and it needs Python.
# The admin tool's playstyle editor shows the same warnings inline, and in game
# "//phantom playstyle check" reports parse problems.

# ---- 6f. the launcher (LivingWorldLauncher\) --------------------------------
# The player entry point is LivingWorldLauncher\LivingWorld.exe: a plain self-contained folder (no .NET
# runtime and no PowerShell needed), never packed into one compressed file. It has its own version and
# release, so a server release reuses the exact same launcher bytes: -BuildLauncher makes a new one.
$launcherAppSrc = Join-Path $DistDir 'launcher-app'
$launcherCsproj = Join-Path $launcherAppSrc 'LivingWorld.csproj'
foreach ($f in @('launcher-version.txt', 'LivingWorld-launcher.zip', 'LivingWorld.exe')) {
    Remove-Item -Path (Join-Path $OutDir $f) -Force -ErrorAction SilentlyContinue
}
$launcherSource = $null
if ($BuildLauncher) {
    if (-not (Test-Path $launcherCsproj)) { Die "-BuildLauncher: launcher source not found at $launcherCsproj." }
    if (-not (Get-Command dotnet -ErrorAction SilentlyContinue)) {
        Die "-BuildLauncher needs the .NET 8 SDK (https://dotnet.microsoft.com/download/dotnet/8.0) on PATH."
    }
    $launcherVersion = ([regex]::Match((Get-Content -Raw $launcherCsproj), '<Version>([^<]+)</Version>')).Groups[1].Value.Trim()
    if ($launcherVersion -notmatch '^\d+\.\d+\.\d+$') { Die "LivingWorld.csproj <Version> must look like 1.2.3 (got '$launcherVersion')." }

    Info "compiling the launcher $launcherVersion as a plain folder (dotnet publish) ..."
    $folderOut = Join-Path $Staging 'launcher-folder'
    & dotnet publish $launcherCsproj -c Release -o $folderOut | Out-Null
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path (Join-Path $folderOut 'LivingWorld.exe'))) { Die "the launcher build failed (dotnet publish)." }
    Remove-Item -Path (Join-Path $folderOut '*.pdb') -Force -ErrorAction SilentlyContinue
    $launcherSource = Join-Path $OutDir 'LivingWorld-launcher.zip'
    [System.IO.Compression.ZipFile]::CreateFromDirectory($folderOut, $launcherSource, [System.IO.Compression.CompressionLevel]::Optimal, $false)

    # The bridge: the same launcher as one self-contained file. Older launchers can only swap a single
    # LivingWorld.exe at the install root; this one moves the install to LivingWorldLauncher\ on its
    # first start. Not compressed. Published with the launcher release and offered to old installs.
    Info "compiling the bridge exe for installs that still have the old launcher ..."
    $bridgeOut = Join-Path $Staging 'launcher-bridge'
    & dotnet publish $launcherCsproj -c Release -o $bridgeOut -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true | Out-Null
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path (Join-Path $bridgeOut 'LivingWorld.exe'))) { Die "the bridge build failed (dotnet publish)." }
    Copy-Item (Join-Path $bridgeOut 'LivingWorld.exe') -Destination (Join-Path $OutDir 'LivingWorld.exe') -Force
    Set-Content -Path (Join-Path $OutDir 'launcher-version.txt') -Value $launcherVersion -Encoding ASCII -NoNewline
    Ok "launcher $launcherVersion built: LivingWorld-launcher.zip, bridge LivingWorld.exe, launcher-version.txt in $OutDir"
} elseif ($wantFull -and -not $SkipLauncherBuild) {
    Info "fetching the published launcher from $LauncherFeed ..."
    try { $feed = Invoke-RestMethod -Uri $LauncherFeed -TimeoutSec 30 }
    catch { Die "No published launcher at $LauncherFeed. Run with -BuildLauncher (first launcher release, or the launcher changed), or -SkipLauncherBuild for a local test pack." }
    $launcherSource = Join-Path $Staging 'LivingWorld-launcher.zip'
    try { Invoke-WebRequest -Uri $feed.folder.url -OutFile $launcherSource -UseBasicParsing -TimeoutSec 300 }
    catch { Die "Could not download the published launcher from $($feed.folder.url)." }
    $hash = (Get-FileHash -Algorithm SHA256 -Path $launcherSource).Hash.ToLowerInvariant()
    if ($hash -ne "$($feed.folder.sha256)".ToLowerInvariant()) { Die "The published launcher does not match its SHA-256 in $LauncherFeed." }
    Ok "using the published launcher $($feed.version) (checksum OK)"
}
if ($wantFull) {
    if ($launcherSource) {
        Expand-Archive -Path $launcherSource -DestinationPath (Join-Path $Pack 'LivingWorldLauncher') -Force
        Ok "launcher placed at LivingWorldLauncher\LivingWorld.exe"
    } else {
        Info "-SkipLauncherBuild: this full pack has no launcher (local test build only)."
    }
}
# The compiled-launcher source and its dev build script are never shipped.
Remove-Item -Path (Join-Path $Pack 'launcher-app') -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item -Path (Join-Path $Pack 'launcher-linux') -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item -Path (Join-Path $Pack 'build-launcher.bat') -Force -ErrorAction SilentlyContinue

# ---- 6g. record the config files as shipped --------------------------------
# The servers keep a tester's own settings when a patch brings a new config file (ConfigUpdates.java). To tell a
# setting the tester changed from an old default they compare with the file as we shipped it, kept under
# config-backup\shipped with the same folders. A full pack carries that record for every config file.
function Test-ConfigFile([string]$rel) {
    return ($rel -replace '/', '\') -match '^(game|login)\\(config\\|modules\\[^\\]+\\config\\)'
}
function Get-ConfigFiles() {
    $found = @()
    $packFull = (Resolve-Path $Pack).Path.TrimEnd('\')
    $dirs = @((Join-Path $Pack 'game\config'), (Join-Path $Pack 'login\config'))
    $modules = Join-Path $Pack 'game\modules'
    if (Test-Path $modules) { foreach ($m in (Get-ChildItem -Path $modules -Directory)) { $dirs += (Join-Path $m.FullName 'config') } }
    foreach ($dir in $dirs) {
        if (-not (Test-Path $dir)) { continue }
        foreach ($f in (Get-ChildItem -Path $dir -Recurse -File)) {
            $rel = $f.FullName.Substring($packFull.Length + 1)
            if (Test-ConfigFile $rel) { $found += $rel }
        }
    }
    return $found
}
$shippedRecord = Join-Path $Pack 'config-backup\shipped'
Remove-Item -Path (Join-Path $Pack 'config-backup') -Recurse -Force -ErrorAction SilentlyContinue
foreach ($rel in (Get-ConfigFiles)) {
    $dst = Join-Path $shippedRecord $rel
    New-Item -ItemType Directory -Path (Split-Path -Parent $dst) -Force | Out-Null
    Copy-Item -Path (Join-Path $Pack $rel) -Destination $dst -Force
}
Ok "shipped config record written to config-backup\shipped"

# ---- 7. zip it -------------------------------------------------------------
if ($wantFull) {
    $outZip = Join-Path $OutDir 'L2J-Offline-OneClick.zip'
    if (Test-Path $outZip) { Remove-Item $outZip -Force }
    Info "compressing final pack (large - please wait) ..."
    # .NET ZipFile handles the ~0.5 GB / tens-of-thousands-of-files JDK tree far better
    # than Compress-Archive. Contents land at the zip root (no extra parent folder).
    [System.IO.Compression.ZipFile]::CreateFromDirectory($Pack, $outZip, [System.IO.Compression.CompressionLevel]::Optimal, $false)
    $sizeMb = [math]::Round((Get-Item $outZip).Length / 1MB, 1)
    Ok "DONE -> $outZip  ($sizeMb MB)"
} else {
    Info "patch only: skipping the full pack zip."
}

# ---- 8. build the incremental patch zip -----------------------------------
# A tiny companion zip holding ONLY the files that changed this release, for
# testers who already installed the full pack: they unzip it OVER their install
# to update without touching their database. The file list lives in
# patch-manifest.txt (paths relative to the pack root); both server JARs are
# always included, including shared bridge changes. No manifest => no patch.
if (-not $wantPatch) {
    Info "full only: skipping the incremental patch zip."
} elseif (Test-Path $manifestPath) {
    Info "building incremental patch zip from patch-manifest.txt ..."
    $patchRoot = Join-Path $Staging 'patch'
    New-Item -ItemType Directory -Path $patchRoot -Force | Out-Null

    # Both freshly built server JARs are always part of a patch, and so is the stamped
    # version file (so a manual overlay update also bumps the recorded version).
    $entries = @('libs\GameServer.jar', 'libs\LoginServer.jar', 'launcher\version.txt')
    foreach ($line in (Get-Content $manifestPath)) {
        $rel = $line.Trim()
        if ($rel -eq '' -or $rel.StartsWith('#')) { continue }
        $entries += ($rel -replace '/', '\')   # accept either slash style in the manifest
    }

    # Config files do not go to their real paths: the launcher that applies the patch would overwrite the tester's
    # edited copies. They go to config-updates\<same path>, and each server installs them at its next start, backing
    # up the old file and keeping the tester's own settings (ConfigUpdates.java).
    $missing = @()
    $staged = @{}
    foreach ($rel in ($entries | Select-Object -Unique)) {
        # The launcher never rides a patch: it updates itself from its own release.
        if ($rel -match '^(LivingWorldLauncher(\\|$)|LivingWorld\.exe$)') { Die "patch-manifest.txt lists '$rel': the launcher is released with -BuildLauncher, not in the patch." }
        $src = Join-Path $Pack $rel
        if (-not (Test-Path $src)) { $missing += $rel; continue }
        $dst = Join-Path $patchRoot $rel
        if (Test-ConfigFile $rel) {
            $dst = Join-Path (Join-Path $patchRoot 'config-updates') $rel
            $staged[$rel.ToLowerInvariant()] = $true
        }
        if (Test-Path $src -PathType Container) {
            # A directory entry (game\data\crests, game\data\skill icons, images): copy the WHOLE tree, every
            # subfolder and file. Copy-Item without -Recurse would create an empty folder here and silently drop
            # the crest sets and icon subfolders, so use the robocopy-based Copy-Tree that mirrors the full tree.
            Copy-Tree $src $dst
        } else {
            New-Item -ItemType Directory -Path (Split-Path -Parent $dst) -Force | Out-Null
            Copy-Item -Path $src -Destination $dst -Force
        }
    }
    # Fail loudly rather than silently shipping an incomplete patch.
    if ($missing.Count -gt 0) { Die ("patch-manifest.txt lists files not present in the built pack:`n  " + ($missing -join "`n  ")) }

    # The record of every config file this patch does NOT change, so the next patch that changes one can keep the
    # tester's settings. Files this patch changes get their record when the server installs them.
    foreach ($rel in (Get-ConfigFiles)) {
        if ($staged.ContainsKey($rel.ToLowerInvariant())) { continue }
        $dst = Join-Path (Join-Path $patchRoot 'config-backup\shipped') $rel
        New-Item -ItemType Directory -Path (Split-Path -Parent $dst) -Force | Out-Null
        Copy-Item -Path (Join-Path $Pack $rel) -Destination $dst -Force
    }
    if ($staged.Count -gt 0) { Info ("config files staged in config-updates (installed by the servers at their next start): " + $staged.Count) }

    $readme = @"
L2 Living Worlds - update patch
===============================

This zip contains ONLY the files that changed in this release. It updates an
EXISTING install WITHOUT touching your database (characters, items, adena).

How to apply:
  1. Stop the server if it is running (Stop-Server.bat).
  2. Copy the folders inside this zip into your existing server folder and let
     them overwrite when asked. The layout matches, so files land in the right
     place.
  3. Start the server again (Start-Server.bat).

Your 'mariadb' folder is NOT in this zip, so your database is never overwritten.

Config files that changed are in the 'config-updates' folder, not at their real
place. The servers install them at their next start: your old file is first
saved to config-backup\before-<version>, then every setting you changed keeps
your value and every other setting takes the new one. CHANGES.txt in that
backup folder lists what was kept.
"@
    Set-Content -Path (Join-Path $patchRoot 'PATCH-README.txt') -Value $readme -Encoding ASCII

    $patchZip = Join-Path $OutDir 'L2J-Offline-Patch.zip'
    if (Test-Path $patchZip) { Remove-Item $patchZip -Force }
    [System.IO.Compression.ZipFile]::CreateFromDirectory($patchRoot, $patchZip, [System.IO.Compression.CompressionLevel]::Optimal, $false)
    $patchMb = [math]::Round((Get-Item $patchZip).Length / 1MB, 2)
    Ok "PATCH -> $patchZip  ($patchMb MB)"
} else {
    Info "no patch-manifest.txt found next to build-pack.ps1 - skipping the incremental patch zip."
}

Write-Host ""
if ($wantFull) {
    Write-Host "Full pack : unzip anywhere and open LivingWorldLauncher\LivingWorld.exe (new testers)." -ForegroundColor Green
}
if (Test-Path (Join-Path $OutDir 'L2J-Offline-Patch.zip')) {
    Write-Host "Patch zip : existing testers update from the launcher, keeping their DB." -ForegroundColor Green
}
if (Test-Path (Join-Path $OutDir 'LivingWorld-launcher.zip')) {
    Write-Host "Launcher  : publish LivingWorld-launcher.zip + bridge LivingWorld.exe + launcher-version.txt as a launcher release." -ForegroundColor Green
}
Write-Host "Cleaning staging..." -ForegroundColor Gray
Remove-Item -Path $Staging -Recurse -Force -ErrorAction SilentlyContinue
