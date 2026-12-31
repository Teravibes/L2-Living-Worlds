using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;

namespace LivingWorld.Core;

// Whole-server backup and restore for the one-click launcher buttons.
//
// A backup is a single portable .zip a player can copy to a USB stick or the
// cloud and keep somewhere safe, and restore on this or a fresh install. It contains:
//   * database.sql    - a full dump of the game database, where every account,
//                        character, item, clan, and quest lives
//   * fpc_memory.json - the brain's persistent player memory, when present
//   * world/log/      - the Living Population world state kept next to its
//                        snapshot in game\log: world clock, clan book, market,
//                        town stock, orders, raids, sieges, custom bots and the
//                        rest. Pure logs (.jsonl, .log, .csv) are left out.
//   * config/game/config/ - the game server settings (Database.ini is left out:
//                        the connection belongs to the machine, not the world)
//   * modules/<id>/   - every module the player added, whole, and the config
//                        folder of each module that ships with the server
//   * manifest.txt    - server version, date, database name and contents
//
// Restore recreates the database from database.sql, puts the memory file back,
// replaces the world state files and copies the settings and modules back. Every
// settings file it overwrites is first saved to config-backup\before-restore-<time>.
// It replaces ALL current progress, so the caller confirms first and stops the
// servers before calling in. A backup made before the world state was included
// (database and memory only) still restores.
//
// Both paths reuse the launcher's existing pieces: the configured MysqlBin, the
// launcher.ini database credentials, and Database.EnsureRunning so the engine is
// up (a backup or a restore is usually run with the game servers stopped).
public sealed class Backup
{
    public const string DatabaseEntry = "database.sql";
    public const string MemoryEntry = "fpc_memory.json";
    public const string ManifestEntry = "manifest.txt";
    public const string WorldFolder = "world";
    public const string ConfigFolder = "config";
    public const string ModulesFolder = "modules";

    // The game server settings that belong to the machine, not the world: never backed
    // up, so a restore on another PC keeps that PC's database connection.
    private static readonly HashSet<string> MachineConfigFiles = new(StringComparer.OrdinalIgnoreCase)
    {
        "Database.ini",
    };

    private readonly LauncherPaths _paths;
    private readonly Config _cfg;
    private readonly Action<string> _log;
    private readonly string _mysqlBin;
    private readonly string _mysqlExe;

    public Backup(LauncherPaths paths, Config cfg, Action<string> log)
    {
        _paths = paths;
        _cfg = cfg;
        _log = log;
        _mysqlBin = paths.ResolveRel(cfg.MysqlBin);
        _mysqlExe = Database.ClientExe(_mysqlBin);
    }

    // A sensible default file name for the Save dialog.
    public static string SuggestedFileName() =>
        $"LivingWorld-backup-{DateTime.Now:yyyyMMdd-HHmm}.zip";

    // ---- backup -----------------------------------------------------------

    public void CreateBackup(string zipPath)
    {
        var dumpExe = FindDumpExe();
        // The DB engine must be up to read from it; start the bundled one if needed.
        new Database(_paths, _cfg, _log).EnsureRunning();

        var work = NewTempDir();
        try
        {
            var sqlFile = Path.Combine(work, DatabaseEntry);
            _log($"Backing up database '{_cfg.Database}' ...");
            DumpDatabase(dumpExe, sqlFile);

            var mem = _paths.BrainMemoryFile;
            bool haveMem = File.Exists(mem);
            if (haveMem)
            {
                File.Copy(mem, Path.Combine(work, MemoryEntry), true);
                _log("Included brain memory.");
            }
            else
            {
                _log("No brain memory file found - skipping it (nothing to include).");
            }

            int worldFiles = CopyWorldState(Path.Combine(work, WorldFolder, "log"));
            _log(worldFiles > 0
                ? $"Included {worldFiles} Living Population world file(s)."
                : "No Living Population world files found - skipping them.");

            int configFiles = CopyTree(GameConfigDir, Path.Combine(work, ConfigFolder, "game", "config"), IsBackedUpConfig);
            _log($"Included {configFiles} settings file(s).");

            var (userModules, coreModules) = CopyModules(Path.Combine(work, ModulesFolder));
            _log($"Included {userModules} added module(s) and the settings of {coreModules} server module(s).");

            File.WriteAllText(Path.Combine(work, ManifestEntry),
                BuildManifest(haveMem, worldFiles, configFiles, userModules, coreModules));

            _log("Packaging ...");
            if (File.Exists(zipPath)) File.Delete(zipPath);
            ZipFile.CreateFromDirectory(work, zipPath, CompressionLevel.Optimal, includeBaseDirectory: false);
            var mb = new FileInfo(zipPath).Length / 1024 / 1024;
            _log($"Backup written: {zipPath} ({mb} MB).");
        }
        finally
        {
            TryDeleteDir(work);
        }
    }

    private void DumpDatabase(string dumpExe, string outFile)
    {
        var args = Database.ClientArgs(_cfg);
        args.Add("--default-character-set=utf8");
        // --databases carries CREATE DATABASE + USE so a restore is self-contained;
        // --add-drop-database makes the restore replace the old database cleanly.
        args.Add("--add-drop-database");
        args.Add("--routines");
        args.Add("--events");
        args.Add("--databases");
        args.Add(_cfg.Database);

        var err = RunToFile(dumpExe, args.ToArray(), outFile);
        if (!File.Exists(outFile) || new FileInfo(outFile).Length == 0)
            throw new LauncherException(
                "The database dump was empty. Is the database engine running, and are the credentials in launcher.ini correct?\n" + err);
    }

    // ---- restore ----------------------------------------------------------

    public void RestoreBackup(string zipPath)
    {
        if (!File.Exists(zipPath))
            throw new LauncherException($"Backup file not found: {zipPath}");
        if (!File.Exists(_mysqlExe))
            throw new LauncherException($"Restore needs {Path.GetFileName(_mysqlExe)} at {_mysqlExe}. Fix MysqlBin in launcher.ini.");

        var work = NewTempDir();
        try
        {
            _log("Opening backup ...");
            Platform.ExtractZip(zipPath, work, overwrite: false);
            var sqlFile = Path.Combine(work, DatabaseEntry);
            if (!File.Exists(sqlFile))
                throw new LauncherException(
                    $"This zip does not look like a Living World backup ({DatabaseEntry} is missing).");

            // The DB engine must be up to import into it.
            new Database(_paths, _cfg, _log).EnsureRunning();

            _log($"Restoring database '{_cfg.Database}' (this replaces current progress) ...");
            ImportSql(sqlFile);

            var mem = Path.Combine(work, MemoryEntry);
            if (File.Exists(mem))
            {
                var target = _paths.BrainMemoryFile;
                var dir = Path.GetDirectoryName(target);
                if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                File.Copy(mem, target, true);
                _log("Restored brain memory.");
            }

            RestoreWorldState(Path.Combine(work, WorldFolder, "log"));
            var saved = Path.Combine(_paths.DistDir, "config-backup", $"before-restore-{DateTime.Now:yyyyMMdd-HHmmss}");
            RestoreSettingsAndModules(work, saved);

            // The database now has tables, so mark the schema installed to stop the
            // first-run installer from ever importing over the restored data.
            File.WriteAllText(_paths.MarkerPath, $"restored {DateTime.Now:s}");
            _log("Restore complete. Start the server to play on the restored data.");
        }
        finally
        {
            TryDeleteDir(work);
        }
    }

    private void ImportSql(string sqlFile)
    {
        var args = Database.ClientArgs(_cfg);
        args.Add("--default-character-set=utf8");
        // The dump carries CREATE DATABASE / USE (from --databases), so no db arg here.

        var (code, err) = RunWithStdinFile(_mysqlExe, args.ToArray(), sqlFile);
        if (code != 0)
            throw new LauncherException("Database import failed. Nothing was started.\n" + err);
    }

    // ---- world state, settings and modules ----------------------------------

    private string GameLogDir => Path.Combine(_paths.GameDir, "log");
    private string GameConfigDir => Path.Combine(_paths.GameDir, "config");

    // A Living Population world state file in game\log: what Wipe server removes, minus the
    // pure logs and analysis exports (decisions/economy/fights .jsonl, hot-hunting.log,
    // samples.csv) that nothing reads back, and half-written .tmp files.
    public static bool IsWorldStateFile(string fileName)
    {
        if (!fileName.StartsWith("LivingPopulation", StringComparison.OrdinalIgnoreCase))
            return false;
        var lower = fileName.ToLowerInvariant();
        return !(lower.Contains(".jsonl") || lower.Contains(".log") || lower.Contains(".csv") || lower.EndsWith(".tmp"));
    }

    private static bool IsBackedUpConfig(string relPath) =>
        !MachineConfigFiles.Contains(Path.GetFileName(relPath));

    private int CopyWorldState(string dest)
    {
        if (!Directory.Exists(GameLogDir)) return 0;
        int n = 0;
        foreach (var file in Directory.GetFiles(GameLogDir))
        {
            if (!IsWorldStateFile(Path.GetFileName(file))) continue;
            Directory.CreateDirectory(dest);
            File.Copy(file, Path.Combine(dest, Path.GetFileName(file)), true);
            n++;
        }
        return n;
    }

    // Added modules go in whole (their code, data and settings), so a fresh install gets
    // them back. Modules that ship with the server only bring their config folder: the
    // install already has their code, in its own version.
    private (int user, int core) CopyModules(string dest)
    {
        int user = 0, core = 0;
        foreach (var m in new Modules(_paths).Scan())
        {
            var id = Path.GetFileName(m.Directory);
            if (m.Core)
            {
                if (CopyTree(Path.Combine(m.Directory, "config"), Path.Combine(dest, id, "config"), _ => true) > 0)
                    core++;
            }
            else
            {
                CopyTree(m.Directory, Path.Combine(dest, id), _ => true);
                user++;
            }
        }
        return (user, core);
    }

    // Replaces the world state files: the old world's files go first, so none of them is
    // left beside the restored database. A backup without world files (made before they
    // were included) leaves the world state to start over, as after a wipe.
    private void RestoreWorldState(string source)
    {
        if (Directory.Exists(GameLogDir))
        {
            foreach (var file in Directory.GetFiles(GameLogDir))
                if (IsWorldStateFile(Path.GetFileName(file)))
                    File.Delete(file);
        }
        if (!Directory.Exists(source))
        {
            _log("This backup has no Living Population world files; the world state starts over.");
            return;
        }
        Directory.CreateDirectory(GameLogDir);
        int n = 0;
        foreach (var file in Directory.GetFiles(source))
        {
            if (!IsWorldStateFile(Path.GetFileName(file))) continue;
            File.Copy(file, Path.Combine(GameLogDir, Path.GetFileName(file)), true);
            n++;
        }
        _log($"Restored {n} Living Population world file(s).");
    }

    private void RestoreSettingsAndModules(string work, string saved)
    {
        var config = Path.Combine(work, ConfigFolder, "game", "config");
        if (Directory.Exists(config))
        {
            int n = RestoreTree(config, GameConfigDir, Path.Combine(saved, "game", "config"), IsBackedUpConfig);
            _log($"Restored {n} settings file(s).");
        }

        var modules = Path.Combine(work, ModulesFolder);
        if (Directory.Exists(modules))
        {
            var installed = new Modules(_paths).Scan()
                .ToDictionary(m => Path.GetFileName(m.Directory), StringComparer.OrdinalIgnoreCase);
            int whole = 0, settings = 0;
            foreach (var dir in Directory.GetDirectories(modules))
            {
                var id = Path.GetFileName(dir);
                var target = Path.Combine(_paths.ModulesDir, id);
                if (installed.ContainsKey(id) || Directory.Exists(target))
                {
                    // Installed here already (a server module, or one the player added again):
                    // keep its code and bring back only its settings.
                    var cfg = Path.Combine(dir, "config");
                    if (Directory.Exists(cfg) &&
                        RestoreTree(cfg, Path.Combine(target, "config"), Path.Combine(saved, "game", "modules", id, "config"), _ => true) > 0)
                        settings++;
                }
                else
                {
                    CopyTree(dir, target, _ => true);
                    whole++;
                }
            }
            _log($"Restored {whole} added module(s) and the settings of {settings} installed module(s).");
        }

        if (Directory.Exists(saved))
            _log($"The settings files that were replaced are saved in {saved}.");
    }

    // Copies every file under source to the same place under dest; returns the count.
    private static int CopyTree(string source, string dest, Func<string, bool> include)
    {
        if (!Directory.Exists(source)) return 0;
        int n = 0;
        foreach (var file in Directory.GetFiles(source, "*", SearchOption.AllDirectories))
        {
            var rel = Path.GetRelativePath(source, file);
            if (!include(rel)) continue;
            var target = Path.Combine(dest, rel);
            Directory.CreateDirectory(Path.GetDirectoryName(target)!);
            File.Copy(file, target, true);
            n++;
        }
        return n;
    }

    // Like CopyTree, but a file it would overwrite with different bytes is first copied
    // under saved, same structure, so the player can get their old settings back.
    private static int RestoreTree(string source, string dest, string saved, Func<string, bool> include)
    {
        int n = 0;
        foreach (var file in Directory.GetFiles(source, "*", SearchOption.AllDirectories))
        {
            var rel = Path.GetRelativePath(source, file);
            if (!include(rel)) continue;
            var target = Path.Combine(dest, rel);
            if (File.Exists(target) && !SameBytes(file, target))
            {
                var keep = Path.Combine(saved, rel);
                Directory.CreateDirectory(Path.GetDirectoryName(keep)!);
                File.Copy(target, keep, true);
            }
            Directory.CreateDirectory(Path.GetDirectoryName(target)!);
            File.Copy(file, target, true);
            n++;
        }
        return n;
    }

    private static bool SameBytes(string a, string b)
    {
        var fa = new FileInfo(a);
        var fb = new FileInfo(b);
        return fa.Length == fb.Length && File.ReadAllBytes(a).AsSpan().SequenceEqual(File.ReadAllBytes(b));
    }

    // ---- process helpers --------------------------------------------------
    // These stream to and from a file so a large dump is never held whole in
    // memory (a mature server's dump can be tens of MB).

    private string RunToFile(string exe, string[] args, string outFile)
    {
        var psi = new ProcessStartInfo
        {
            FileName = exe,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardErrorEncoding = Encoding.UTF8,
            WorkingDirectory = _mysqlBin,
        };
        foreach (var a in args) psi.ArgumentList.Add(a);

        using var p = Process.Start(psi) ?? throw new LauncherException($"Failed to start: {exe}");
        var err = new StringBuilder();
        p.ErrorDataReceived += (_, e) => { if (e.Data != null) err.AppendLine(e.Data); };
        p.BeginErrorReadLine();

        using (var fs = new FileStream(outFile, FileMode.Create, FileAccess.Write))
        {
            p.StandardOutput.BaseStream.CopyTo(fs);
        }
        p.WaitForExit();
        var errText = err.ToString().Trim();
        if (p.ExitCode != 0)
            throw new LauncherException($"{Path.GetFileName(exe)} failed (code {p.ExitCode}).\n" + errText);
        return errText;
    }

    private (int code, string err) RunWithStdinFile(string exe, string[] args, string inFile)
    {
        var psi = new ProcessStartInfo
        {
            FileName = exe,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardErrorEncoding = Encoding.UTF8,
            WorkingDirectory = _mysqlBin,
        };
        foreach (var a in args) psi.ArgumentList.Add(a);

        using var p = Process.Start(psi) ?? throw new LauncherException($"Failed to start: {exe}");
        var err = new StringBuilder();
        p.ErrorDataReceived += (_, e) => { if (e.Data != null) err.AppendLine(e.Data); };
        p.OutputDataReceived += (_, __) => { };
        p.BeginErrorReadLine();
        p.BeginOutputReadLine();

        using (var fs = new FileStream(inFile, FileMode.Open, FileAccess.Read))
        {
            fs.CopyTo(p.StandardInput.BaseStream);
            p.StandardInput.Close();
        }
        p.WaitForExit();
        return (p.ExitCode, err.ToString().Trim());
    }

    // ---- misc -------------------------------------------------------------

    private string FindDumpExe()
    {
        var candidate = Platform.FindTool(_mysqlBin, Platform.DbDumpNames);
        if (candidate == null)
            throw new LauncherException(
                $"No {Platform.ToolNames(Platform.DbDumpNames)} found in {_mysqlBin}. Fix MysqlBin in launcher.ini.");
        return candidate;
    }

    private string BuildManifest(bool haveMem, int worldFiles, int configFiles, int userModules, int coreModules)
    {
        var version = File.Exists(_paths.VersionPath)
            ? File.ReadAllText(_paths.VersionPath).Trim()
            : "unknown";
        var sb = new StringBuilder();
        sb.AppendLine("Living World backup");
        sb.AppendLine($"created={DateTime.Now:yyyy-MM-dd HH:mm:ss}");
        sb.AppendLine($"server_version={version}");
        sb.AppendLine($"database={_cfg.Database}");
        sb.AppendLine($"includes_brain_memory={(haveMem ? "yes" : "no")}");
        sb.AppendLine($"world_state_files={worldFiles}");
        sb.AppendLine($"settings_files={configFiles}");
        sb.AppendLine($"added_modules={userModules}");
        sb.AppendLine($"server_module_settings={coreModules}");
        return sb.ToString();
    }

    private static string NewTempDir()
    {
        var dir = Path.Combine(Path.GetTempPath(), "lw-backup-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(dir);
        return dir;
    }

    private static void TryDeleteDir(string dir)
    {
        try { if (Directory.Exists(dir)) Directory.Delete(dir, true); } catch { /* best effort */ }
    }
}
