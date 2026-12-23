using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Runtime.Versioning;
using System.Text;

namespace LivingWorld.Core;

// The few places where Windows and Linux differ, kept in one file so the rest of Core reads the
// same on both. The Windows launcher (launcher-app) and the Linux launcher (launcher-linux) compile
// the same Core sources; every Windows branch here does exactly what the code did before.
public static class Platform
{
    [SupportedOSPlatformGuard("windows")]
    [UnsupportedOSPlatformGuard("windows")]
    public static bool IsWindows => OperatingSystem.IsWindows();

    // "java" -> "java.exe" on Windows, "java" on Linux.
    public static string Exe(string name) => IsWindows ? name + ".exe" : name;

    // The first program of the given names that exists in dir (names without .exe).
    public static string? FindTool(string dir, params string[] names) =>
        names.Select(n => Path.Combine(dir, Exe(n))).FirstOrDefault(File.Exists);

    // "mariadb-dump.exe / mysqldump.exe" for messages.
    public static string ToolNames(params string[] names) => string.Join(" / ", names.Select(Exe));

    // Database programs. Linux MariaDB packages name them mariadb, mariadbd, mariadb-admin ... with
    // the old mysql names as links; Windows zips ship the mysql names. The first name is the one
    // shown in messages when none is found.
    public static string[] DbServerNames => IsWindows ? new[] { "mysqld" } : new[] { "mariadbd", "mysqld" };
    public static string[] DbClientNames => IsWindows ? new[] { "mysql" } : new[] { "mariadb", "mysql" };
    public static string[] DbAdminNames => new[] { "mariadb-admin", "mysqladmin" };
    public static string[] DbDumpNames => new[] { "mariadb-dump", "mysqldump" };

    // On Linux the mysql client treats host "localhost" as "use the Unix socket", which the
    // bundled MariaDB does not listen on at the system path. Force TCP, as on Windows.
    public static void AddDbClientOptions(List<string> args)
    {
        if (!IsWindows) args.Add("--protocol=TCP");
    }

    // ---- processes ---------------------------------------------------------

    // Starts a long-running child on Linux that outlives the launcher: its own session (setsid,
    // which keeps the same PID because the child is not a group leader), no terminal, output to
    // logFile or nowhere. Returns the process of the program itself.
    public static Process StartDetached(string exe, IEnumerable<string> args, string workingDir, string? logFile = null)
    {
        var redirect = logFile == null ? ">/dev/null 2>&1" : ">>\"$LW_LOG\" 2>&1";
        var psi = new ProcessStartInfo
        {
            FileName = "/bin/sh",
            WorkingDirectory = workingDir,
            UseShellExecute = false,
        };
        psi.ArgumentList.Add("-c");
        psi.ArgumentList.Add((HasSetsid() ? "exec setsid \"$0\" \"$@\" " : "exec \"$0\" \"$@\" ") + "</dev/null " + redirect);
        psi.ArgumentList.Add(exe);
        foreach (var a in args) psi.ArgumentList.Add(a);
        if (logFile != null)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(logFile)!);
            psi.Environment["LW_LOG"] = logFile;
        }
        return Process.Start(psi) ?? throw new LauncherException($"Failed to start: {exe}");
    }

    // The portable MariaDB for Linux (the glibc bintar) is linked against libaio.so.1. Debian 13,
    // Ubuntu 24.04 and their offspring renamed that library to libaio.so.1t64, so mariadbd would not
    // start there. When only the new name exists, a link with the old name is made in the database
    // folder and that folder is put on LD_LIBRARY_PATH for the programs the launcher starts.
    public static void PrepareBundledDbLibraries(string dbBaseDir)
    {
        if (OperatingSystem.IsWindows()) return;
        var dirs = new List<string>();
        try
        {
            string[] system = { "/usr/lib/x86_64-linux-gnu", "/lib/x86_64-linux-gnu", "/usr/lib64", "/lib64", "/usr/lib", "/lib" };
            bool Has(string name) => system.Any(d => File.Exists(Path.Combine(d, name)));
            if (!Has("libaio.so.1"))
            {
                var renamed = system.Select(d => Path.Combine(d, "libaio.so.1t64")).FirstOrDefault(File.Exists);
                if (renamed != null)
                {
                    var compat = Path.Combine(dbBaseDir, "lib-compat");
                    Directory.CreateDirectory(compat);
                    var link = Path.Combine(compat, "libaio.so.1");
                    if (!File.Exists(link)) File.CreateSymbolicLink(link, renamed);
                    dirs.Add(compat);
                }
            }
        }
        catch { /* best effort: a real problem shows up in the database start log */ }
        if (dirs.Count == 0) return;
        var current = Environment.GetEnvironmentVariable("LD_LIBRARY_PATH") ?? "";
        var parts = current.Split(':', StringSplitOptions.RemoveEmptyEntries).ToList();
        foreach (var d in Enumerable.Reverse(dirs))
            if (!parts.Contains(d)) parts.Insert(0, d);
        Environment.SetEnvironmentVariable("LD_LIBRARY_PATH", string.Join(':', parts));
    }

    private static bool? _setsid;
    private static bool HasSetsid() =>
        _setsid ??= new[] { "/usr/bin/setsid", "/bin/setsid" }.Any(File.Exists) || FindOnPath("setsid") != null;

    public static string? FindOnPath(string name)
    {
        var path = Environment.GetEnvironmentVariable("PATH") ?? "";
        foreach (var dir in path.Split(Path.PathSeparator))
        {
            if (string.IsNullOrWhiteSpace(dir)) continue;
            try
            {
                var c = Path.Combine(dir.Trim(), name);
                if (File.Exists(c)) return c;
            }
            catch { /* malformed PATH entry - ignore */ }
        }
        return null;
    }

    // Splits a command line the way Windows programs do (spaces separate, double quotes group,
    // \" is a quote), so the argument strings the launcher builds mean the same on Linux.
    public static List<string> SplitCommandLine(string line)
    {
        var result = new List<string>();
        var cur = new StringBuilder();
        bool inQuotes = false, any = false;
        for (int i = 0; i < line.Length; i++)
        {
            char c = line[i];
            if (c == '\\' && i + 1 < line.Length && line[i + 1] == '"')
            {
                cur.Append('"');
                i++;
                any = true;
            }
            else if (c == '"')
            {
                inQuotes = !inQuotes;
                any = true;
            }
            else if (char.IsWhiteSpace(c) && !inQuotes)
            {
                if (any) result.Add(cur.ToString());
                cur.Clear();
                any = false;
            }
            else
            {
                cur.Append(c);
                any = true;
            }
        }
        if (any) result.Add(cur.ToString());
        return result;
    }

    // Terminal emulators tried, in order, to show an interactive script on Linux (brain setup).
    // Each entry is the program and the arguments that come before the command to run.
    private static readonly (string Exe, string[] Pre)[] Terminals =
    {
        ("x-terminal-emulator", new[] { "-e" }),
        ("gnome-terminal", new[] { "--" }),
        ("konsole", new[] { "-e" }),
        ("xfce4-terminal", new[] { "-x" }),
        ("mate-terminal", new[] { "-x" }),
        ("tilix", new[] { "-e" }),
        ("kitty", Array.Empty<string>()),
        ("alacritty", new[] { "-e" }),
        ("foot", Array.Empty<string>()),
        ("xterm", new[] { "-e" }),
    };

    // Opens a terminal window running the given command. Returns false when no terminal is found.
    public static bool StartInTerminal(string exe, IEnumerable<string> args, string workingDir)
    {
        foreach (var (term, pre) in Terminals)
        {
            var path = FindOnPath(term);
            if (path == null) continue;
            var psi = new ProcessStartInfo { FileName = path, WorkingDirectory = workingDir, UseShellExecute = false };
            foreach (var p in pre) psi.ArgumentList.Add(p);
            psi.ArgumentList.Add(exe);
            foreach (var a in args) psi.ArgumentList.Add(a);
            try
            {
                Process.Start(psi);
                return true;
            }
            catch { /* try the next one */ }
        }
        return false;
    }

    // Opens a folder, file or web address with the desktop's default program.
    public static void Open(string target)
    {
        if (IsWindows)
        {
            Process.Start(new ProcessStartInfo(target) { UseShellExecute = true, Verb = "open" });
            return;
        }
        var psi = new ProcessStartInfo { FileName = FindOnPath("xdg-open") ?? "xdg-open", UseShellExecute = false };
        psi.ArgumentList.Add(target);
        Process.Start(psi);
    }

    // ---- files ---------------------------------------------------------------

    public static void MakeExecutable(string path)
    {
        if (OperatingSystem.IsWindows() || !File.Exists(path)) return;
        try
        {
            var mode = File.GetUnixFileMode(path);
            File.SetUnixFileMode(path, mode | UnixFileMode.UserExecute | UnixFileMode.GroupExecute | UnixFileMode.OtherExecute);
        }
        catch { /* best effort */ }
    }

    // ZipFile.ExtractToDirectory, plus on Linux: entry names written with backslashes by older
    // Windows tools become folders, and shell scripts and programs keep or get their execute bit.
    public static void ExtractZip(string zipPath, string destDir, bool overwrite = true)
    {
        if (OperatingSystem.IsWindows())
        {
            ZipFile.ExtractToDirectory(zipPath, destDir, overwriteFiles: overwrite);
            return;
        }

        var root = Path.GetFullPath(destDir);
        if (!root.EndsWith(Path.DirectorySeparatorChar)) root += Path.DirectorySeparatorChar;
        Directory.CreateDirectory(root);
        using var zip = ZipFile.OpenRead(zipPath);
        foreach (var entry in zip.Entries)
        {
            var rel = entry.FullName.Replace('\\', '/');
            var target = Path.GetFullPath(Path.Combine(root, rel));
            if (!target.StartsWith(root, StringComparison.Ordinal))
                throw new IOException($"The archive entry {entry.FullName} points outside the target folder.");
            if (rel.EndsWith('/'))
            {
                Directory.CreateDirectory(target);
                continue;
            }
            Directory.CreateDirectory(Path.GetDirectoryName(target)!);
            if (!overwrite && File.Exists(target))
                throw new IOException($"{target} already exists.");
            entry.ExtractToFile(target, overwrite: true);

            // Unix permission bits sit in the high 16 bits of the external attributes when the
            // zip was made on Linux; archives made on Windows carry none.
            int unixMode = (entry.ExternalAttributes >> 16) & 0x1FF;
            if (unixMode != 0)
            {
                try { File.SetUnixFileMode(target, (UnixFileMode)unixMode); } catch { /* best effort */ }
            }
            else if (target.EndsWith(".sh", StringComparison.Ordinal))
            {
                MakeExecutable(target);
            }
        }
    }
}
