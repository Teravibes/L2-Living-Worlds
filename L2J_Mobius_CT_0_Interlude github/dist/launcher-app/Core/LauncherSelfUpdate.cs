using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Reflection;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace LivingWorld.Core;

public sealed record FeedAsset(string Name, string Url, long Size, string Sha256);

public sealed record LauncherRelease(string Version, string Notes, FeedAsset Folder);

// The launcher updates itself from its own feed (launcher.json on the update CDN, written by
// publish-release.sh), separately from the server releases in releases.json. A launcher version
// is one fixed zip of the LivingWorldLauncher folder, so most server releases do not touch it.
//
// An update never renames or overwrites the running exe. It goes in three steps:
//   1. StageAsync downloads the zip into launcher\downloads, checks its size and SHA-256, and
//      unpacks it to launcher\downloads\LivingWorldLauncher-<version>.
//   2. When the player clicks to restart, StartFinish starts the NEW exe from that staged folder
//      and this launcher closes.
//   3. The new exe (FinishUpdate) waits for the old one to exit, swaps the staged copy in as
//      LivingWorldLauncher\ (keeping the old folder until the swap succeeds) and starts it.
public sealed class LauncherSelfUpdate
{
    // The Linux launcher is a different build with its own feed and versions.
    public static string LauncherFeed => Updater.UpdateBase + (Platform.IsWindows ? "/launcher.json" : "/launcher-linux.json");
    public const string FinishArg = "--finish-update";

    private readonly LauncherPaths _paths;

    public LauncherSelfUpdate(LauncherPaths paths) => _paths = paths;

    public static string RunningVersion()
    {
        var v = Assembly.GetEntryAssembly()?.GetName().Version;
        return v == null ? "0" : $"{v.Major}.{v.Minor}.{v.Build}";
    }

    // Only the installed folder launcher updates itself. A development build, or the bridge
    // running from the install root, does not.
    public bool CanSelfUpdate =>
        !_paths.IsSourceCheckout && SamePath(Environment.ProcessPath, _paths.AppExe);

    public static async Task<LauncherRelease> FetchAsync()
    {
        var json = await Downloads.GetStringAsync(LauncherFeed);
        var root = JsonDocument.Parse(json).RootElement;
        var version = Str(root, "version");
        if (version.Length == 0 || !root.TryGetProperty("folder", out var folder))
            throw new LauncherException("The launcher feed is incomplete.");
        var asset = Asset(folder);
        if (asset.Url.Length == 0 || asset.Sha256.Length == 0)
            throw new LauncherException("The launcher feed has no checked download for the launcher.");
        return new LauncherRelease(version, Str(root, "notes"), asset);
    }

    // The newer launcher release, or null when this one is current (or cannot update itself).
    public async Task<LauncherRelease?> CheckAsync()
    {
        if (!CanSelfUpdate) return null;
        var release = await FetchAsync();
        return Updater.CompareBase(Updater.BaseVersion(release.Version), RunningVersion()) > 0 ? release : null;
    }

    // Download, check and unpack a launcher release. Returns the unpacked folder.
    public async Task<string> StageAsync(LauncherRelease release, IProgress<double> progress, Action<string> log)
    {
        var zip = Path.Combine(_paths.DownloadsDir, $"launcher-{release.Version}.zip");
        var dir = Path.Combine(_paths.DownloadsDir, $"{LauncherPaths.AppFolderName}-{release.Version}");
        Downloads.TryDeleteDir(dir);

        log($"Downloading the launcher {release.Version} ({release.Folder.Size / (1024.0 * 1024.0):0.0} MB) ...");
        await Downloads.DownloadVerifiedAsync(release.Folder.Url, zip, release.Folder.Size, release.Folder.Sha256, progress);
        log("Launcher download checked (SHA-256 OK). Unpacking ...");
        try
        {
            Platform.ExtractZip(zip, dir);
        }
        finally
        {
            Downloads.TryDelete(zip);
        }
        if (!File.Exists(Path.Combine(dir, LauncherPaths.ExeName)))
        {
            Downloads.TryDeleteDir(dir);
            throw new LauncherException($"The launcher download has no {LauncherPaths.ExeName} inside.");
        }
        Platform.MakeExecutable(Path.Combine(dir, LauncherPaths.ExeName));
        return dir;
    }

    // Start the staged launcher to finish the swap. The caller then shuts down.
    public static void StartFinish(string stagedDir)
    {
        var psi = new ProcessStartInfo
        {
            FileName = Path.Combine(stagedDir, LauncherPaths.ExeName),
            WorkingDirectory = stagedDir,
            UseShellExecute = false,
        };
        psi.ArgumentList.Add(FinishArg);
        psi.ArgumentList.Add(Environment.ProcessId.ToString());
        Process.Start(psi);
    }

    // Runs in the staged launcher (started with --finish-update <old pid>). Swaps the staged
    // folder in as LivingWorldLauncher\ and starts it. Returns an error message, or null.
    public static string? FinishUpdate(string[] args)
    {
        try
        {
            int idx = Array.IndexOf(args, FinishArg);
            if (idx >= 0 && idx + 1 < args.Length && int.TryParse(args[idx + 1], out var pid))
            {
                try { using var previous = Process.GetProcessById(pid); previous.WaitForExit(60000); }
                catch { /* already gone */ }
            }

            var paths = LauncherPaths.Discover();
            var source = Path.TrimEndingDirectorySeparator(AppContext.BaseDirectory);
            var target = paths.AppDir;
            if (SamePath(source, target))
                return "The launcher update was started from the wrong folder.";

            var fresh = target + ".new";
            var old = target + ".old";
            Downloads.TryDeleteDir(fresh);
            Downloads.TryDeleteDir(old);
            CopyTree(source, fresh);

            // The old launcher has exited, so its folder can be moved aside. Retry for a few
            // seconds while Windows releases the last file handles.
            Retry(() => { if (Directory.Exists(target)) Directory.Move(target, old); });
            try
            {
                Retry(() => Directory.Move(fresh, target));
            }
            catch
            {
                if (!Directory.Exists(target) && Directory.Exists(old)) Directory.Move(old, target);
                throw;
            }
            Downloads.TryDeleteDir(old);
            Platform.MakeExecutable(Path.Combine(target, LauncherPaths.ExeName));

            Process.Start(new ProcessStartInfo
            {
                FileName = Path.Combine(target, LauncherPaths.ExeName),
                WorkingDirectory = target,
                UseShellExecute = false,
            });
            return null;
        }
        catch (Exception ex)
        {
            return "The launcher update could not be finished: " + ex.Message +
                   "\n\nYour previous launcher is unchanged. Open it again and retry the update.";
        }
    }

    // Housekeeping on a normal start of the installed launcher: removes the staged copy of an
    // update that has finished, the single-file launcher (or bridge) at the install root, and
    // the old script launchers, which antivirus programs flag and the launcher has replaced.
    // Never runs in a source checkout, where those scripts are development files.
    public static void CleanupAfterStart(LauncherPaths paths, Action<string> log)
    {
        if (paths.IsSourceCheckout || !SamePath(Environment.ProcessPath, paths.AppExe)) return;

        if (Directory.Exists(paths.DownloadsDir))
        {
            foreach (var dir in Directory.GetDirectories(paths.DownloadsDir, LauncherPaths.AppFolderName + "-*"))
                Downloads.TryDeleteDir(dir);
            foreach (var zip in Directory.GetFiles(paths.DownloadsDir, "launcher-*.zip*"))
                Downloads.TryDelete(zip);
        }
        Downloads.TryDeleteDir(paths.AppDir + ".old");
        Downloads.TryDeleteDir(paths.AppDir + ".new");

        if (!Platform.IsWindows) return; // the script launchers and the root exe exist only in Windows installs

        int removed = 0;
        foreach (var rel in ObsoleteFiles)
        {
            var f = Path.Combine(paths.DistDir, rel);
            if (!File.Exists(f)) continue;
            try { File.Delete(f); removed++; } catch { /* retried next start */ }
        }
        if (removed > 0)
            log($"Removed {removed} old script launcher file(s); this launcher does their work now.");

        // The root exe may still be closing (the bridge starts this launcher and then exits).
        var rootFiles = new[] { paths.RootExe, paths.RootExe + ".old", paths.RootExe + ".new" };
        for (int i = 0; i < 40 && rootFiles.Any(File.Exists); i++)
        {
            foreach (var f in rootFiles) Downloads.TryDelete(f);
            if (rootFiles.Any(File.Exists)) Thread.Sleep(500);
        }
        if (File.Exists(paths.RootExe))
            log($"[warn] Could not remove the old {LauncherPaths.ExeName} from the server folder; it is retried at the next start.");
    }

    // Shipped by older packs; replaced by the compiled launcher. Paths relative to the install root.
    public static readonly IReadOnlyList<string> ObsoleteFiles = new[]
    {
        "Start-Server.bat",
        "Stop-Server.bat",
        Path.Combine("scripts", "Check-Updates.bat"),
        Path.Combine("launcher", "launcher.ps1"),
        Path.Combine("launcher", "stop.ps1"),
        Path.Combine("launcher", "update.ps1"),
    };

    public static bool SamePath(string? a, string? b)
    {
        if (string.IsNullOrEmpty(a) || string.IsNullOrEmpty(b)) return false;
        return string.Equals(
            Path.TrimEndingDirectorySeparator(Path.GetFullPath(a)),
            Path.TrimEndingDirectorySeparator(Path.GetFullPath(b)),
            StringComparison.OrdinalIgnoreCase);
    }

    private static void CopyTree(string src, string dst)
    {
        Directory.CreateDirectory(dst);
        foreach (var dir in Directory.GetDirectories(src))
            CopyTree(dir, Path.Combine(dst, Path.GetFileName(dir)));
        foreach (var file in Directory.GetFiles(src))
        {
            var target = Path.Combine(dst, Path.GetFileName(file));
            File.Copy(file, target, overwrite: true);
            if (!OperatingSystem.IsWindows())
            {
                try { File.SetUnixFileMode(target, File.GetUnixFileMode(file)); } catch { /* best effort */ }
            }
        }
    }

    private static void Retry(Action action)
    {
        for (int i = 0; ; i++)
        {
            try { action(); return; }
            catch (IOException) when (i < 20) { Thread.Sleep(500); }
            catch (UnauthorizedAccessException) when (i < 20) { Thread.Sleep(500); }
        }
    }

    internal static FeedAsset Asset(JsonElement e) => new(
        Str(e, "name"), Str(e, "url"),
        e.TryGetProperty("size", out var s) && s.ValueKind == JsonValueKind.Number ? s.GetInt64() : 0,
        Str(e, "sha256"));

    private static string Str(JsonElement e, string prop) =>
        e.TryGetProperty(prop, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";
}
