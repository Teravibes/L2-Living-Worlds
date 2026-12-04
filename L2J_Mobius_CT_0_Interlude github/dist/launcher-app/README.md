# Living World Launcher (compiled)

A real, compiled Windows launcher for the offline server. It is
`LivingWorldLauncher\LivingWorld.exe` in the install: a plain self-contained folder
(the exe plus the .NET runtime and DLLs, nothing packed or compressed), so the
player installs nothing and never touches PowerShell. `Start-Server.bat` /
`Stop-Server.bat` stay in the repository as developer fallbacks only. It also hosts the config
editor (l2admin) in an in-app WebView2 window via its Config Editor button.

## What it does

- **One Play button**: pre-flight, start the DB engine, install the schema on
  the first run only, start the login and game servers, optionally start the FPC
  brain, then optionally launch the game client, all with a live progress bar.
- **Status lights**: live DB / login / game / brain readouts.
- **Server center**: one native window for game and login logs, opened automatically
  by Play or reopened with **Server center** above the launcher log. Search and
  All levels / Info / Warnings / Errors / Debug filters are independent per service.
  Pause freezes that service's view while ingestion and file logging continue;
  Resume displays the latest retained entries. Ctrl+C copies selected log rows.
  Closing the window leaves the servers running; use the launcher's Stop button.
  **Collect logs** saves the current and previous run of both servers as one .zip
  for a bug report.
- **Log cleanup**: Play removes numbered log files beyond the last 5 per log and
  rotates GM audit files over 20 MB. Living Population state in `game\log` is
  never touched.
- **Live metrics**: real connected players and Living Population bots are
  world-wide; heap used / maximum and process uptime follow the selected service.
  Offline traders and phantoms are excluded from the real player count. Live
  characters and cold simulated bots are both included in the living bot count. Missing or stale
  metrics show `--`, never stale population numbers as live values.
- **News**: the latest full releases from the public repo.
- **Update**: downloads the `-patch` overlay into `launcher\downloads`, checks its
  SHA-256, then stops the server and applies it; your database and customized
  configs are never touched. The launcher updates itself from its own release
  (`launcher.json`): it checks the new folder's SHA-256, restarts into it and swaps
  the folders after the old one closed (`Core/LauncherSelfUpdate.cs`). Older installs
  with the single-file launcher are moved by the bridge (`Core/Bridge.cs`), see
  `dist/launcher/README.md`.
- **Settings**: edits `launcher.ini` in place (comments preserved), so no file
  needs to be hand-edited, and includes a **Set up / configure brain** button
  that runs the interactive `setup_brain.bat` (installs Python, pick Ollama or
  DeepSeek) in its own window for first-time brain setup.

It reuses the existing on-disk contract exactly: `dist\launcher\launcher.ini`,
the `.db_installed` marker, and the `.processes.json` registry are the same
files the PowerShell scripts use, so the two can coexist during the transition.

The compiled launcher starts Java with `-Djava.awt.headless=true` and
`-Dlivingworld.serverCenter=true`. Both server JARs must be rebuilt together with
the launcher. The Java bridge writes only local files: `game/log/server-center.json`
and `login/log/server-center.json` every two seconds, plus rotating UTF-8
`server-center.0.jsonl` / `.1.jsonl` journals in each log directory (two 4 MiB
files). Ordinary server file logging remains enabled. The window retains the
latest 2,000 entries per service and reads bounded chunks on a background thread.
No ports, database access or remote data sharing are added. Script-only starts
retain the existing Swing windows and do not enable this bridge.

## Build

Needs the .NET 8 SDK (build machine only): <https://dotnet.microsoft.com/download/dotnet/8.0>

For development, run `build-launcher.bat` from the `dist` folder. It runs
`dotnet publish -c Release` into `dist\LivingWorldLauncher\`. Publish settings
(self-contained win-x64 folder, no single file, no compression) live in
`LivingWorld.csproj`.

Releases: bump `<Version>` in `LivingWorld.csproj` only when the launcher changed,
then run `build-pack.ps1 -BuildLauncher` (or the workflow's **launcher** input). It
writes `LivingWorld-launcher.zip` (the folder), the bridge `LivingWorld.exe` (the
same code as one file, for older installs) and `launcher-version.txt`, which the
publish job puts in `launcher.json`. A published launcher version is never
overwritten.

## Layout

```
launcher-app/
  LivingWorld.csproj        project + publish settings
  App.xaml(.cs)             app entry, global error guard
  MainWindow.xaml(.cs)      launcher window (news, status, Play, progress)
  ServerCenterWindow.xaml(.cs) unified login/game log viewer and live metrics
  SettingsWindow.xaml(.cs)  launcher.ini editor
  Core/
    LauncherPaths.cs        dist-root discovery + well-known paths
    Ini.cs / Config.cs      launcher.ini read/write + snapshot
    Java.cs / Ports.cs      Java detection, TCP port probes
    ProcessRegistry.cs      launcher-owned process tracking (start/stop safety)
    Proc.cs                 process launch + command capture helpers
    Database.cs             engine start, first-run init, schema install
    Backup.cs               whole-server backup + restore (one .zip)
    Servers.cs              login/game/brain/client start + safe stop
    ServerCenter.cs         bounded JSONL tail, per-service pause/filter state, live metrics
    ServerLogs.cs           old log cleanup on Play + Collect logs zip
    Boot.cs                 the Play sequence
    Updater.cs              news feed + patch download/apply (SHA-256 checked)
    Downloads.cs            checked downloads into launcher\downloads
    LauncherSelfUpdate.cs   launcher.json, staged launcher update and folder swap, start-up cleanup
    Bridge.cs               moves an old single-file install to LivingWorldLauncher\
    Shortcut.cs             the optional desktop shortcut
```

The Core classes are deliberately free of UI so the boot/stop/update logic can
be unit-tested or reused without WPF.

## Server center checks

On Windows with JDK 25 and the .NET SDK, run
`powershell -ExecutionPolicy Bypass -File tests/server-center/run.ps1` from the
Java project folder. The isolated probes check bridge opt-in, structured logs,
exceptions, UTF-8, metrics and log rotation, then exercise the native window's
pause, filtering and service switching. They render full and minimum-size WPF
previews under the repository's `build/server-center-tests/preview` without
starting game servers, connecting to a database or opening a desktop window.
