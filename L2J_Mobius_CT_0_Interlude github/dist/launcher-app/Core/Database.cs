using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace LivingWorld.Core;

// Starts the database engine and, on a first run only, installs the schema.
// Faithful port of steps 2 and 3 of launcher.ps1, including the safety guard
// that never imports over a database that already has tables.
public sealed class Database
{
    private readonly LauncherPaths _paths;
    private readonly Config _cfg;
    private readonly Action<string> _log;

    private readonly string _mysqlBin;
    private readonly string _mysqlExe;
    private readonly string _mysqldExe;
    private readonly string _dataDir;

    public Database(LauncherPaths paths, Config cfg, Action<string> log)
    {
        _paths = paths;
        _cfg = cfg;
        _log = log;
        _mysqlBin = paths.ResolveRel(cfg.MysqlBin);
        _mysqlExe = ClientExe(_mysqlBin);
        _mysqldExe = ServerExe(_mysqlBin);
        _dataDir = cfg.BundledDb ? paths.ResolveRel(cfg.DataDir) : "";
    }

    // The database engine and client in a bin folder: mysqld.exe / mysql.exe on Windows,
    // mariadbd / mariadb (or the mysql names) on Linux. When none exists the first name is
    // returned so messages show where it was expected.
    public static string ServerExe(string bin) =>
        Platform.FindTool(bin, Platform.DbServerNames) ?? Path.Combine(bin, Platform.Exe(Platform.DbServerNames[0]));

    public static string ClientExe(string bin) =>
        Platform.FindTool(bin, Platform.DbClientNames) ?? Path.Combine(bin, Platform.Exe(Platform.DbClientNames[0]));

    // Connection options for the mysql/mariadb command line programs.
    public static List<string> ClientArgs(Config cfg)
    {
        var args = new List<string> { "-h", cfg.DbHost, "-P", cfg.DbPort, "-u", cfg.DbUser };
        if (!string.IsNullOrEmpty(cfg.DbPassword)) args.Add($"--password={cfg.DbPassword}");
        Platform.AddDbClientOptions(args);
        return args;
    }

    public void EnsureRunning()
    {
        int port = _cfg.DbPortNumber;
        if (Ports.IsOpen(port))
        {
            _log($"Database already running on port {port}.");
            return;
        }

        if (!_cfg.AutoStartMysql)
            throw new LauncherException($"Nothing is listening on port {port} and AutoStartMysql=false. Start your DB and retry.");

        if (!File.Exists(_mysqldExe))
            throw new LauncherException($"DB not running and {Path.GetFileName(_mysqldExe)} not found at {_mysqldExe}. Fix MysqlBin in launcher.ini.");

        if (_cfg.BundledDb)
        {
            Platform.PrepareBundledDbLibraries(BaseDir);
            InitBundledIfNeeded();
            _log($"Starting bundled MariaDB (port {port}) ...");
            if (Platform.IsWindows)
            {
                var args = $"--datadir=\"{_dataDir}\" --port={port} --skip-name-resolve --console";
                if (!string.IsNullOrEmpty(_cfg.BindAddress))
                    args += $" --bind-address={_cfg.BindAddress}"; // only this PC can reach the database (BindAddress in launcher.ini)
                Proc.StartHidden(_mysqldExe, args, _mysqlBin);
            }
            else
            {
                Directory.CreateDirectory(Path.GetDirectoryName(LinuxStartLog)!);
                File.WriteAllText(LinuxStartLog, "");
                Platform.StartDetached(_mysqldExe, LinuxServerArgs(port), _mysqlBin, LinuxStartLog);
            }
        }
        else if (!Platform.IsWindows)
        {
            // A system MariaDB/MySQL on Linux runs as a service owned by its own user; starting
            // mysqld from here would run it as the player with no rights to its data folder.
            throw new LauncherException($"Nothing is listening on port {port}. Start your database service first (for example: sudo systemctl start mariadb) and retry.");
        }
        else
        {
            _log($"Starting mysqld from {_mysqlBin} ...");
            Proc.StartHidden(_mysqldExe, "", _mysqlBin);
        }

        if (Ports.WaitOpen(port, 60))
            _log($"Database is up on port {port}.");
        else
            throw new LauncherException(Platform.IsWindows
                ? $"The database did not open port {port} within 60s. Check its hidden console for errors, and avoid folder paths with spaces."
                : $"The database did not open port {port} within 60s.{LinuxStartProblem()} Check {LinuxErrorLog} for errors.");
    }

    // ---- Linux bundled MariaDB -------------------------------------------------
    // A portable MariaDB (the linux-systemd/glibc bintar) runs from the install folder: it must
    // read no system my.cnf (--no-defaults, always the first option), find its own share/ files
    // (--basedir, the folder above bin/) and keep its socket, pid and error log out of system
    // folders that a normal user cannot write.

    private string BaseDir => Path.GetDirectoryName(Path.TrimEndingDirectorySeparator(_mysqlBin)) ?? _mysqlBin;
    private string LinuxErrorLog => Path.Combine(_dataDir, "mariadb.err");
    // What mariadbd itself printed before its error log opened, such as a missing system library.
    private string LinuxStartLog => Path.Combine(_paths.LauncherDir, "logs", "mariadb-start.log");

    private string LinuxStartProblem()
    {
        try
        {
            if (!File.Exists(LinuxStartLog)) return "";
            var text = File.ReadAllText(LinuxStartLog).Trim();
            if (text.Length == 0) return "";
            if (text.Length > 600) text = text[^600..];
            var hint = text.Contains("error while loading shared libraries")
                ? " Your Linux is missing a system library that the bundled database needs (named above). Install it with your package manager and press Play again."
                : "";
            return $" It printed:\n{text}\n{hint}";
        }
        catch { return ""; }
    }

    // The socket path must stay under the Unix limit of 107 bytes; a deep install folder falls
    // back to the temp folder. Nothing uses the socket (every client connects over TCP), but the
    // server always opens one.
    private string LinuxSocket(int port)
    {
        var inData = Path.Combine(_dataDir, "mariadb.sock");
        return inData.Length < 100 ? inData : Path.Combine(Path.GetTempPath(), $"livingworld-mariadb-{port}.sock");
    }

    private static bool RunningAsRoot => Environment.UserName == "root";

    private List<string> LinuxServerArgs(int port)
    {
        var args = new List<string>
        {
            "--no-defaults",
            $"--basedir={BaseDir}",
            $"--datadir={_dataDir}",
            $"--port={port}",
            $"--socket={LinuxSocket(port)}",
            $"--pid-file={Path.Combine(_dataDir, "mariadb.pid")}",
            $"--log-error={LinuxErrorLog}",
            "--skip-name-resolve",
        };
        if (!string.IsNullOrEmpty(_cfg.BindAddress))
            args.Add($"--bind-address={_cfg.BindAddress}"); // only this PC can reach the database (BindAddress in launcher.ini)
        if (RunningAsRoot) args.Add("--user=root"); // mariadbd refuses to run as root without it
        return args;
    }

    private void InitBundledIfNeeded()
    {
        bool needInit = !Directory.Exists(Path.Combine(_dataDir, "mysql"))
                     && !File.Exists(Path.Combine(_dataDir, "ibdata1"));
        if (!needInit) return;

        _log($"First run - initializing bundled MariaDB data dir at {_dataDir} ...");
        // A partial dir left by a failed attempt breaks init - start clean.
        if (Directory.Exists(_dataDir))
        {
            try { Directory.Delete(_dataDir, true); } catch { /* best effort */ }
        }
        Directory.CreateDirectory(_dataDir);

        if (!Platform.IsWindows)
        {
            InitBundledLinux();
            return;
        }

        string? installExe = new[] { "mariadb-install-db.exe", "mysql_install_db.exe" }
            .Select(n => Path.Combine(_mysqlBin, n))
            .FirstOrDefault(File.Exists);
        if (installExe == null)
            throw new LauncherException($"Bundled MariaDB is missing mariadb-install-db.exe / mysql_install_db.exe in {_mysqlBin}.");

        // The Windows mariadb-install-db.exe only accepts --datadir; a plain init
        // creates root@localhost with an empty password, which is what the server
        // config expects. Progress is logged to stderr, so it is not fatal here.
        var r = Proc.Run(installExe, new[] { $"--datadir={_dataDir}" }, _mysqlBin);
        foreach (var line in SplitLines(r.StdOut).Concat(SplitLines(r.StdErr)))
            _log("    " + line);
        if (r.ExitCode != 0)
            throw new LauncherException($"MariaDB data dir initialization failed (code {r.ExitCode}). See messages above.");
        _log("MariaDB data dir initialized.");
    }

    // The Linux install script lives in scripts/ of the bintar (bin/ in some packages). By default it
    // gives root@localhost socket-only login, which the game server cannot use over TCP;
    // "normal" creates root with an empty password for localhost, 127.0.0.1 and ::1, the same
    // as the Windows init.
    private void InitBundledLinux()
    {
        var installScript = new[]
            {
                Path.Combine(BaseDir, "scripts", "mariadb-install-db"),
                Path.Combine(BaseDir, "scripts", "mysql_install_db"),
                Path.Combine(_mysqlBin, "mariadb-install-db"),
                Path.Combine(_mysqlBin, "mysql_install_db"),
            }
            .FirstOrDefault(File.Exists);
        if (installScript == null)
            throw new LauncherException($"Bundled MariaDB is missing scripts/mariadb-install-db in {BaseDir}.");
        Platform.MakeExecutable(installScript);

        var args = new List<string>
        {
            "--no-defaults",
            $"--basedir={BaseDir}",
            $"--datadir={_dataDir}",
            "--auth-root-authentication-method=normal",
            "--skip-test-db",
        };
        if (RunningAsRoot) args.Add("--user=root");

        var r = Proc.Run(installScript, args.ToArray(), BaseDir);
        foreach (var line in SplitLines(r.StdOut).Concat(SplitLines(r.StdErr)))
            _log("    " + line);
        if (r.ExitCode != 0)
            throw new LauncherException($"MariaDB data dir initialization failed (code {r.ExitCode}). See messages above.");
        _log("MariaDB data dir initialized.");
    }

    public void InstallSchemaIfNeeded()
    {
        bool marked = File.Exists(_paths.MarkerPath);
        if (!File.Exists(_mysqlExe))
        {
            if (marked)
            {
                _log("Database schema already installed.");
                return;
            }
            throw new LauncherException($"First-run install needs {Path.GetFileName(_mysqlExe)} at {_mysqlExe}. Fix MysqlBin in launcher.ini.");
        }

        var baseArgs = BaseMysqlArgs();
        var dbName = _cfg.Database;

        // SAFETY: never import over a database that already has tables - several
        // SQL files DROP TABLE before recreating, which would wipe a live server.
        var count = Proc.Run(_mysqlExe, baseArgs.Concat(new[]
        {
            "-N", "-B", "-e",
            $"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='{dbName}';"
        }).ToArray());
        if (count.ExitCode != 0)
        {
            if (marked)
            {
                // Same as before the empty-database check: the game server reports a real connection problem.
                _log("Database schema already installed (could not count its tables to double-check).");
                return;
            }
            throw new LauncherException("Could not connect to the database. Check DB credentials in launcher.ini.");
        }

        int tables = int.TryParse(count.StdOut.Trim(), out var t) ? t : 0;
        if (marked)
        {
            if (tables > 0)
            {
                _log("Database schema already installed.");
                return;
            }
            // The database was emptied or its data folder deleted (a manual wipe) while the
            // first-run marker stayed behind. Install the schema again instead of starting
            // the server on an empty database.
            _log($"Database '{dbName}' is empty although it was installed before (was it deleted?) - installing it again ...");
            File.Delete(_paths.MarkerPath);
        }
        else if (tables > 0)
        {
            _log($"Existing database '{dbName}' detected ({tables} tables) - skipping install to protect your data.");
            File.WriteAllText(_paths.MarkerPath, $"pre-existing db, install skipped {DateTime.Now:s}");
            return;
        }

        _log($"First run detected, empty database - installing '{dbName}' schema ...");
        var create = Proc.Run(_mysqlExe, baseArgs.Concat(new[]
        {
            "-e", $"CREATE DATABASE IF NOT EXISTS `{dbName}` CHARACTER SET utf8 COLLATE utf8_unicode_ci;"
        }).ToArray());
        if (create.ExitCode != 0)
            throw new LauncherException("Could not connect / create database. Check DB credentials in launcher.ini.");

        var dbArgs = baseArgs.Concat(new[] { dbName }).ToArray();
        foreach (var group in new[] { "login", "game" })
        {
            var sqlDir = Path.Combine(_paths.DbInstallerDir, "sql", group);
            if (!Directory.Exists(sqlDir))
            {
                _log($"No {group} SQL folder, skipping.");
                continue;
            }
            var files = Directory.GetFiles(sqlDir, "*.sql").OrderBy(Path.GetFileName, StringComparer.Ordinal).ToList();
            _log($"{group} : {files.Count} tables");
            foreach (var f in files)
            {
                var sql = File.ReadAllText(f);
                var import = Proc.Run(_mysqlExe, dbArgs, stdinText: sql);
                if (import.ExitCode != 0)
                    throw new LauncherException($"Error importing {Path.GetFileName(f)}");
            }
        }

        File.WriteAllText(_paths.MarkerPath, $"installed {DateTime.Now:s}");
        _log("Schema installed.");
    }

    // Wipe server: drops the whole game database and the first-run marker, so the
    // next InstallSchemaIfNeeded builds a fresh, empty world. The engine must be up.
    public void DropDatabase()
    {
        if (!File.Exists(_mysqlExe))
            throw new LauncherException($"Wiping the server needs {Path.GetFileName(_mysqlExe)} at {_mysqlExe}. Fix MysqlBin in launcher.ini.");
        var dbName = _cfg.Database;
        if (string.IsNullOrWhiteSpace(dbName) || dbName.Contains('`'))
            throw new LauncherException($"The database name '{dbName}' in launcher.ini is not valid.");

        _log($"Dropping database '{dbName}' ...");
        var drop = Proc.Run(_mysqlExe, BaseMysqlArgs().Concat(new[] { "-e", $"DROP DATABASE IF EXISTS `{dbName}`;" }).ToArray());
        if (drop.ExitCode != 0)
            throw new LauncherException("Could not drop the database: " + drop.StdErr.Trim());
        if (File.Exists(_paths.MarkerPath)) File.Delete(_paths.MarkerPath);
        _log("Database dropped.");
    }

    private string[] BaseMysqlArgs() => ClientArgs(_cfg).ToArray();

    private static IEnumerable<string> SplitLines(string s) =>
        string.IsNullOrEmpty(s)
            ? Array.Empty<string>()
            : s.Split('\n').Select(l => l.TrimEnd('\r')).Where(l => l.Length > 0);
}
