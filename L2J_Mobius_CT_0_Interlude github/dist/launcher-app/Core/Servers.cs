using System;
using System.Diagnostics;
using System.IO;
using System.Linq;

namespace LivingWorld.Core;

// Launches and stops the Java servers, the optional brain, and the game client.
// Ports step 4 (and the client step) of launcher.ps1 and all of stop.ps1.
public sealed class Servers
{
    private readonly LauncherPaths _paths;
    private readonly Config _cfg;
    private readonly Action<string> _log;

    private const string GameServerRole = "Game Server";
    // Must match ShutdownRequestManager.FILE on the game server.
    private const string ShutdownRequestFile = "shutdown.request";
    // The server checks for the request every second.
    private const int AcknowledgeTimeoutSeconds = 5;
    // Saving every player and phantom plus the server tables, and a fixed 5 second
    // pause at the end of the stock shutdown.
    private const int SaveTimeoutSeconds = 120;

    public Servers(LauncherPaths paths, Config cfg, Action<string> log)
    {
        _paths = paths;
        _cfg = cfg;
        _log = log;
    }

    public void StartLoginAndGame(ProcessRegistry registry, string javaExe)
    {
        var serverExe = Java.ServerExe(javaExe);

        if (_cfg.StartLogin)
        {
            StartJavaServer(registry, serverExe, "Login Server", _paths.LoginDir, Path.Combine("..", "libs", "LoginServer.jar"), _paths.LoginJar);
            // Let the login server bind before the game server registers with it.
            System.Threading.Thread.Sleep(3000);
        }
        if (_cfg.StartGame)
        {
            StartJavaServer(registry, serverExe, GameServerRole, _paths.GameDir, Path.Combine("..", "libs", "GameServer.jar"), _paths.GameJar);
        }
    }

    private void StartJavaServer(ProcessRegistry registry, string serverExe, string name, string workDir, string jarRelative, string jarFull)
    {
        if (!File.Exists(jarFull))
            throw new LauncherException($"{name} jar not found at {jarFull} (build with 'ant' and copy the jar into libs).");

        var cfgPath = Path.Combine(workDir, "java.cfg");
        var jvmParams = File.Exists(cfgPath) ? File.ReadAllText(cfgPath).Trim() : "";
        var args = $"{jvmParams} -Djava.awt.headless=true -Dlivingworld.serverCenter=true -jar \"{jarRelative}\"".Trim();

        _log($"Launching {name} ...");
        var process = Proc.StartHidden(serverExe, args, workDir);
        registry.Register(name, process, Path.GetFileName(jarFull));
        _log($"{name} started (PID {process.Id}).");
    }

    public void StartBrainIfEnabled(ProcessRegistry registry)
    {
        if (!_cfg.StartBrain) return;

        var brainBat = _paths.FindBrainSetup();
        if (brainBat == null)
        {
            _log($"StartBrain=true but {LauncherPaths.BrainSetupName} not found in brain or next to dist - skipping.");
            return;
        }

        // --auto is non-interactive: the brain starts only if it has already been
        // configured (.env + .venv); otherwise it exits without prompting, so boot
        // never hangs waiting for input.
        //
        // Launch it VISIBLE. The brain's console is its only interface - it shows
        // the request/response log and is where the user presses CTRL+C to stop it.
        // A hidden window would leave the brain running with nothing to see, which
        // looks like it never started. This matches double-clicking setup_brain.bat.
        _log("Launching FPC brain (auto - only if already configured) ...");
        if (!Platform.IsWindows)
        {
            // Linux: no console window to show it in, so the brain runs detached and its output
            // goes to a log file the player can open (or the Settings brain button shows it live).
            var brainLog = Path.Combine(_paths.LauncherDir, "logs", "brain.log");
            var linuxProcess = Platform.StartDetached("/bin/bash", new[] { brainBat, "--auto" }, Path.GetDirectoryName(brainBat)!, brainLog);
            registry.Register("FPC Brain", linuxProcess, Path.GetFileName(brainBat));
            _log($"Brain launch requested (PID {linuxProcess.Id}). Its output goes to {brainLog}. Run the brain setup in Settings once to configure it if needed.");
            return;
        }
        var process = Proc.StartVisible("cmd.exe", $"/c \"{brainBat}\" --auto", _paths.DistDir);
        registry.Register("FPC Brain", process, Path.GetFileName(brainBat));
        _log($"Brain launch requested (PID {process.Id}). Run setup_brain.bat once to configure it if needed.");
    }

    // Optionally launch the L2 client, waiting for the game port so it does not
    // come up to a dead server list. The client is deliberately NOT registered:
    // Stop leaves it open (it simply disconnects).
    public void LaunchClientIfEnabled()
    {
        if (!_cfg.LaunchClient) return;

        if (string.IsNullOrEmpty(_cfg.ClientExe))
        {
            _log("LaunchClient=true but ClientExe is blank in launcher.ini - skipping.");
            return;
        }
        if (!File.Exists(_cfg.ClientExe))
        {
            _log($"Game client not found at: {_cfg.ClientExe} - skipping (fix the client path in settings).");
            return;
        }

        if (_cfg.StartGame)
        {
            _log("Waiting for the game server (port 7777) before launching the client ...");
            // First boot compiles datapack scripts, which can take a while; launch
            // anyway if it is still not up by then.
            if (!Ports.WaitOpen(Ports.Game, 180))
                _log("Game port 7777 not open yet - launching the client anyway.");
        }

        var clientDir = Path.GetDirectoryName(_cfg.ClientExe) ?? _paths.DistDir;
        _log($"Launching game client: {_cfg.ClientExe}");
        if (Platform.IsWindows)
            Proc.StartVisible(_cfg.ClientExe, clientDir);
        else
            StartLinuxClient(clientDir);
        _log("Game client launched.");
    }

    // The Interlude client is a Windows program: on Linux it runs through the command in
    // [client] RunWith (wine by default; a Lutris or Proton command works too). A blank RunWith
    // starts ClientExe itself, for a script or a native wrapper.
    private void StartLinuxClient(string clientDir)
    {
        var runWith = Platform.SplitCommandLine(_cfg.ClientRunWith);
        var logFile = Path.Combine(_paths.LauncherDir, "logs", "client.log");
        if (runWith.Count == 0)
        {
            Platform.MakeExecutable(_cfg.ClientExe);
            Platform.StartDetached(_cfg.ClientExe, Array.Empty<string>(), clientDir, logFile);
            return;
        }
        var exe = runWith[0];
        if (!exe.Contains('/'))
            exe = Platform.FindOnPath(exe) ?? throw new LauncherException($"'{runWith[0]}' (the client's Run with command) was not found. Install Wine, or change Run with in settings.");
        var args = runWith.Skip(1).Append(_cfg.ClientExe).ToList();
        Platform.StartDetached(exe, args, clientDir, logFile);
    }

    // ---- shutdown ----------------------------------------------------------

    public bool StopAll()
    {
        bool hadFailure = StopRecordedProcesses();
        StopBundledDatabase(ref hadFailure);
        return !hadFailure;
    }

    private bool StopRecordedProcesses()
    {
        _log("Stopping launcher-owned processes ...");
        if (!File.Exists(_paths.RegistryPath))
        {
            _log("No process registry found; nothing the launcher started is being targeted.");
            return false;
        }

        System.Collections.Generic.List<ProcessRecord> records;
        try { records = ProcessRegistry.Load(_paths.RegistryPath); }
        catch
        {
            _log("[FAIL] Process registry is unreadable; refusing to guess which processes belong to the server.");
            return true;
        }

        // Stop the game server first, while the login server it reports logouts to
        // is still up.
        records = records.OrderBy(r => r.Role == GameServerRole ? 0 : 1).ToList();

        bool hadFailure = false;
        foreach (var r in records)
        {
            Process process;
            try { process = Process.GetProcessById(r.Id); }
            catch
            {
                _log($"{r.Role} is already stopped (stale PID {r.Id}).");
                continue;
            }

            if (!ProcessRegistry.IsAlive(r))
            {
                _log($"[FAIL] PID {r.Id} no longer matches the recorded {r.Role}; it was not terminated.");
                hadFailure = true;
                continue;
            }

            if (r.Role == GameServerRole && StopGameServerGracefully(process))
            {
                _log($"{r.Role} saved and stopped (PID {r.Id}).");
                continue;
            }

            try
            {
                process.Kill(entireProcessTree: true);
                process.WaitForExit(10000);
                _log($"{r.Role} stopped (PID {r.Id}).");
            }
            catch (Exception ex)
            {
                _log($"[FAIL] Could not stop {r.Role} (PID {r.Id}): {ex.Message}");
                hadFailure = true;
            }
        }

        if (!hadFailure)
        {
            try { File.Delete(_paths.RegistryPath); } catch { /* best effort */ }
        }
        else
        {
            _log($"The process registry was retained for inspection: {_paths.RegistryPath}");
        }
        return hadFailure;
    }

    // Killing the game server skips every save, so players roll back to the last
    // periodic store (CharacterDataStoreInterval, 15 minutes by default). Ask it to
    // shut down the normal way first: ShutdownRequestManager on the server picks up
    // the request file, deletes it as an acknowledgement, saves every player and
    // server table, then exits. Returns false when the caller should fall back to
    // killing the process: a server too old to know the file, one still booting, or
    // one that did not finish in time.
    private bool StopGameServerGracefully(Process process)
    {
        var request = Path.Combine(_paths.GameDir, ShutdownRequestFile);
        try
        {
            File.WriteAllText(request, "shutdown");
        }
        catch (Exception ex)
        {
            _log($"Could not ask the Game Server to save and stop ({ex.Message}).");
            return false;
        }

        _log("Asking the Game Server to save all characters and stop ...");
        var acknowledged = WaitUntil(() => !File.Exists(request) || process.HasExited, AcknowledgeTimeoutSeconds);
        if (!acknowledged)
        {
            try { File.Delete(request); } catch { /* best effort */ }
            _log("[WARN] The Game Server did not answer the stop request (still starting, or an older server build). Stopping it the hard way; progress since the last autosave may be lost.");
            return false;
        }

        if (process.WaitForExit(SaveTimeoutSeconds * 1000))
            return true;

        _log($"[WARN] The Game Server was still saving after {SaveTimeoutSeconds} seconds. Stopping it the hard way; some progress may be lost.");
        return false;
    }

    private static bool WaitUntil(Func<bool> condition, int seconds)
    {
        var deadline = DateTime.UtcNow.AddSeconds(seconds);
        while (DateTime.UtcNow < deadline)
        {
            if (condition()) return true;
            System.Threading.Thread.Sleep(250);
        }
        return condition();
    }

    private void StopBundledDatabase(ref bool hadFailure)
    {
        if (!_cfg.BundledDb)
        {
            _log("External MySQL/MariaDB mode; database left running.");
            return;
        }

        int port = _cfg.DbPortNumber;
        if (!Ports.IsOpen(port))
        {
            _log($"Bundled MariaDB is already stopped on port {port}.");
            return;
        }

        var mysqlBin = _paths.ResolveRel(_cfg.MysqlBin);
        string? adminExe = Platform.FindTool(mysqlBin, Platform.DbAdminNames);
        if (adminExe == null)
        {
            _log($"[FAIL] MariaDB admin client not found in configured MysqlBin: {mysqlBin}");
            hadFailure = true;
            return;
        }

        var args = new System.Collections.Generic.List<string> { "-h", _cfg.DbHost, $"--port={port}", "-u", _cfg.DbUser };
        if (!string.IsNullOrEmpty(_cfg.DbPassword)) args.Add($"--password={_cfg.DbPassword}");
        Platform.AddDbClientOptions(args);
        args.Add("shutdown");

        var r = Proc.Run(adminExe, args.ToArray());
        if (r.ExitCode != 0)
        {
            _log($"[FAIL] Bundled MariaDB shutdown failed on {_cfg.DbHost}:{port} (exit code {r.ExitCode}).");
            hadFailure = true;
            return;
        }
        if (!Ports.WaitClosed(port, 15))
        {
            _log($"[FAIL] MariaDB accepted shutdown but port {port} is still open.");
            hadFailure = true;
            return;
        }
        _log($"Bundled MariaDB stopped on port {port}.");
    }
}
