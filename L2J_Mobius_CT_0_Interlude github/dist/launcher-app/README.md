# Living World Launcher (compiled)

A real, compiled Windows launcher for the offline server. It is the single
self-contained `LivingWorld.exe` the player runs: install nothing, no console
windows, never touch PowerShell to install or launch. `Start-Server.bat` /
`Stop-Server.bat` remain as a script-only fallback. It also hosts the config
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
- **Update**: downloads and applies the `-patch` overlay with a progress bar;
  your database and customized configs are never touched.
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

From the `dist` folder:

```bat
build-launcher.bat
```

That runs `dotnet publish -c Release` and copies the result to
`dist\LivingWorld.exe`. Publish settings (single file, self-contained, win-x64)
live in `LivingWorld.csproj`.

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
    Updater.cs              news feed + patch download/apply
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
