using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;

namespace LivingWorld.Core;

// Log housekeeping for game\log and login\log.
//
// log.cfg keeps 5 numbered files per log (java0.log is the current run, java1.log
// the run before, and so on). TrimOldRuns runs before the servers start and
// removes numbered files past that, which older settings (20 files of 100 MB)
// left behind. It only matches the log file names below: game\log also holds
// Living Population world state (LivingPopulation*.json / .txt), which must never
// be touched here.
//
// CollectForReport zips the current and previous run of each server for a bug
// report, so a tester who restarted after a bug still sends the run that had it.
public static class ServerLogs
{
    public const int KeepFiles = 5;
    public const long GmAuditLimit = 20L * 1024 * 1024;

    // The numbered log files written by log.cfg and ServerCenterBridge, with their stale .lck lock files.
    private static readonly Regex Numbered = new(
        @"^(java|error|chat|gmaudit|item|audit|enchantitem|enchantskill|accounting|admin-commands|server-center\.)(\d+)\.(log|jsonl)(\.lck)?$",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    // Current and previous run of each server: the main log, the error log and the server center journal.
    private static readonly string[] ReportFiles =
    {
        "java0.log", "java1.log", "error0.log", "error1.log",
        "server-center.0.jsonl", "server-center.1.jsonl", "server-center.json",
    };

    public static string SuggestedReportName() =>
        $"LivingWorld-logs-{DateTime.Now:yyyyMMdd-HHmm}.zip";

    public static void TrimOldRuns(LauncherPaths paths, Action<string> log)
    {
        int removed = 0;
        foreach (var dir in LogDirs(paths))
        {
            if (!Directory.Exists(dir)) continue;
            foreach (var file in Directory.GetFiles(dir))
            {
                var match = Numbered.Match(Path.GetFileName(file));
                if (!match.Success || !int.TryParse(match.Groups[2].Value, out int index) || index < KeepFiles) continue;
                if (TryDelete(file, log)) removed++;
            }
        }

        // GM audit files (one per GM name) append forever: keep one older copy once a file grows past the limit.
        var gmAudit = Path.Combine(paths.GameDir, "log", "GMAudit");
        if (Directory.Exists(gmAudit))
        {
            foreach (var file in Directory.GetFiles(gmAudit, "*.txt"))
            {
                try
                {
                    if (new FileInfo(file).Length <= GmAuditLimit) continue;
                    File.Move(file, file + ".1", true);
                    removed++;
                }
                catch (Exception ex)
                {
                    log("[warn] could not rotate " + file + ": " + ex.Message);
                }
            }
        }

        if (removed > 0)
            log($"Log cleanup: removed or rotated {removed} old log file(s). The last {KeepFiles} of each log are kept.");
    }

    // Returns how many files went into the zip.
    public static int CollectForReport(LauncherPaths paths, string zipPath, string version)
    {
        var tmp = zipPath + ".tmp";
        File.Delete(tmp);
        try
        {
            int count = WriteReport(paths, tmp, version);
            File.Move(tmp, zipPath, true);
            return count;
        }
        catch
        {
            try { File.Delete(tmp); } catch { /* best effort */ }
            throw;
        }
    }

    private static int WriteReport(LauncherPaths paths, string zipPath, string version)
    {
        int count = 0;
        using var zip = ZipFile.Open(zipPath, ZipArchiveMode.Create);
        foreach (var (name, dir) in new[] { ("game", Path.Combine(paths.GameDir, "log")), ("login", Path.Combine(paths.LoginDir, "log")) })
        {
            foreach (var fileName in ReportFiles)
            {
                var file = Path.Combine(dir, fileName);
                if (!File.Exists(file)) continue;
                var entry = zip.CreateEntry(name + "/" + fileName, CompressionLevel.Optimal);
                entry.LastWriteTime = File.GetLastWriteTime(file);
                // The running server keeps its current log open; share it so the copy works while it runs.
                using var source = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
                using var target = entry.Open();
                source.CopyTo(target);
                count++;
            }
        }

        var manifest = new StringBuilder()
            .AppendLine("Living World logs for a bug report")
            .AppendLine("Version: " + (string.IsNullOrEmpty(version) ? "unknown" : version))
            .AppendLine("Collected: " + DateTime.Now.ToString("yyyy-MM-dd HH:mm"))
            .AppendLine()
            .AppendLine("java0.log and error0.log are the current (or last) run, java1.log and error1.log the run before it.");
        using (var writer = new StreamWriter(zip.CreateEntry("manifest.txt").Open(), new UTF8Encoding(false)))
            writer.Write(manifest.ToString());
        return count;
    }

    private static IEnumerable<string> LogDirs(LauncherPaths paths)
    {
        yield return Path.Combine(paths.GameDir, "log");
        yield return Path.Combine(paths.LoginDir, "log");
    }

    private static bool TryDelete(string file, Action<string> log)
    {
        try
        {
            File.Delete(file);
            return true;
        }
        catch (Exception ex)
        {
            log("[warn] could not remove " + file + ": " + ex.Message);
            return false;
        }
    }
}
