# Living World Launcher for Linux

The Linux version of the launcher in `../launcher-app`. It has the same windows, the same teal and brass
look and the same buttons: Play, Stop, status lights, What's new and Launcher log, Server center, Settings,
Modules (with module settings and updates), Config editor, Check for updates, Back up progress and
Restore progress, and the compact view.

It is a separate program because the Windows launcher is built on WPF and WebView2, which only exist on
Windows. This one uses [Avalonia](https://avaloniaui.net/) (MIT licence). Everything below the windows
is shared: the project compiles `../launcher-app/Core/*.cs` directly, so a fix in `Core` reaches both
launchers. `Core/Platform.cs` holds the parts that differ between the two systems.

## How it differs from the Windows launcher

- **Config editor**: there is no WebView2 on Linux, so the editor (`tools/l2admin/index.html`) opens in
  the player's own browser. `ConfigEditorServer.cs` serves it from a small web server inside the
  launcher, listening on 127.0.0.1 only, on a random port, under a random secret path. Every file
  request also needs that secret in a header, must come from the same address, and may only touch the
  server folder or a folder the player picked. `Assets/webview-shim.js` gives the page the same
  `chrome.webview` messages as the Windows window, so `native-bridge.js` and the editor are unchanged.
- **Database**: the pack ships the portable MariaDB for Linux (`mariadb/`, the glibc bintar). It is set
  up with `scripts/mariadb-install-db` on the first start and runs with `--no-defaults`, its socket, pid
  and error log inside `mariadb/data`. A MariaDB installed with the package manager also works: point
  Settings at it and leave DataDir empty; the launcher then asks the player to start the service.
- **Game client**: the client is a Windows program. Settings has a "Run with" box (default `wine`) that
  can hold any command, for example a Lutris or Proton wrapper. Its output goes to `launcher/logs/client.log`.
- **Brain**: Settings starts `setup_brain.sh` in a terminal window. With the server, it runs in the
  background and writes to `launcher/logs/brain.log`.
- **Shortcut**: on the first start the launcher offers a desktop entry for the desktop and the
  applications menu.
- **Updates**: the same patch zip as Windows. The launcher updates itself from `launcher-linux.json`.

## Building

```bash
cd "L2J_Mobius_CT_0_Interlude github/dist/launcher-linux"
dotnet publish -c Release -o out      # .NET 8 SDK; self-contained linux-x64 folder, out/LivingWorld
```

The release build is made by `dist/launcher/build-linux-pack.sh` (see `dist/launcher/README.md`).
The launcher has its own version, `<Version>` in `LivingWorld.Linux.csproj`.
