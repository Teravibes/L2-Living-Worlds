using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text.Json;
using System.Threading.Tasks;

namespace LivingWorld.Core;

public sealed record NewsItem(string Title, string Tag, DateTimeOffset? Date, string Body);

public sealed record UpdateInfo(string InstalledTag, string LatestTag);

// News panel + patch/update, both driven by the public releases feed: releases.json on the
// update CDN, in GitHub's releases API format (written by dist/launcher/publish-release.sh).
// Releases come in pairs: vX.Y.Z (full pack) and vX.Y.Z-patch (overlay). The
// news panel shows the full releases (and patch-only releases); the updater downloads and applies the
// matching -patch overlay. Every asset carries its SHA-256 (publish-release.sh), checked before
// anything is applied. The launcher itself updates separately (LauncherSelfUpdate).
public sealed class Updater
{
    public const string LiveUpdateBase = "https://updates.l2livingworlds.space";

    // For testing only: the environment variable LIVINGWORLD_UPDATE_BASE points both feeds and their
    // downloads at another address (tools/test_update_feed.py serves one on localhost), so a test
    // never touches the feed players use. Set it in the console that starts the launcher.
    public static readonly string UpdateBase = TestBase() ?? LiveUpdateBase;
    public static readonly bool IsTestFeed = UpdateBase != LiveUpdateBase;
    public static string UpdateFeed => UpdateBase + "/releases.json";

    private static string? TestBase()
    {
        var v = Environment.GetEnvironmentVariable("LIVINGWORLD_UPDATE_BASE")?.Trim().TrimEnd('/');
        return string.IsNullOrEmpty(v) ? null : v;
    }

    private readonly LauncherPaths _paths;

    public Updater(LauncherPaths paths) => _paths = paths;

    public string InstalledTag()
    {
        try
        {
            if (File.Exists(_paths.VersionPath))
                return File.ReadAllText(_paths.VersionPath).Trim();
        }
        catch { /* fall through */ }
        return "";
    }

    private async Task<JsonElement> FetchReleasesAsync()
    {
        var json = await Downloads.GetStringAsync(UpdateFeed);
        return JsonDocument.Parse(json).RootElement;
    }

    // Releases for the news panel, newest first: every full release, plus a patch
    // release whose version never got a full release (a patch-only update). A
    // patch with a matching full release is left out, since the full release
    // carries the notes for that version.
    public async Task<List<NewsItem>> FetchNewsAsync()
    {
        var releases = await FetchReleasesAsync();

        var fullBases = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var rel in releases.EnumerateArray())
        {
            if (Bool(rel, "draft")) continue;
            var tag = Str(rel, "tag_name");
            if (!tag.EndsWith("-patch", StringComparison.OrdinalIgnoreCase))
                fullBases.Add(BaseVersion(tag));
        }

        var items = new List<NewsItem>();
        foreach (var rel in releases.EnumerateArray())
        {
            if (Bool(rel, "draft")) continue;
            var tag = Str(rel, "tag_name");
            if (tag.EndsWith("-patch", StringComparison.OrdinalIgnoreCase) && fullBases.Contains(BaseVersion(tag))) continue;

            var name = Str(rel, "name");
            if (string.IsNullOrWhiteSpace(name)) name = tag;
            DateTimeOffset? date = DateTimeOffset.TryParse(Str(rel, "published_at"), out var d) ? d : null;
            items.Add(new NewsItem(name, tag, date, Str(rel, "body").Trim()));
        }
        return items;
    }

    public async Task<UpdateInfo?> CheckAsync()
    {
        var releases = await FetchReleasesAsync();
        string latestBase = "", latestTag = "";
        foreach (var rel in releases.EnumerateArray())
        {
            if (Bool(rel, "draft")) continue;
            var tag = Str(rel, "tag_name");
            var b = BaseVersion(tag);
            if (b.Length == 0) continue;
            if (latestBase.Length == 0 || CompareBase(b, latestBase) > 0)
            {
                latestBase = b;
                // Prefer the plain vX.Y.Z tag over its -patch companion as the label.
                latestTag = "v" + b;
            }
        }
        if (latestBase.Length == 0) return null;

        var installed = InstalledTag();
        var installedBase = BaseVersion(installed);
        // No installed version stamp => treat as older than anything.
        if (installedBase.Length != 0 && CompareBase(installedBase, latestBase) >= 0)
            return null;

        return new UpdateInfo(installed.Length == 0 ? "(unknown)" : installed, latestTag);
    }

    // Download the -patch overlay for latestTag and apply it over the install.
    // stopServers is invoked first (the files are in use while the server runs).
    public async Task ApplyPatchAsync(string latestTag, IProgress<double> progress, Action<string> log, Action stopServers)
    {
        var releases = await FetchReleasesAsync();

        JsonElement patch = default;
        bool found = false;
        foreach (var rel in releases.EnumerateArray())
        {
            if (Str(rel, "tag_name").Equals($"{latestTag}-patch", StringComparison.OrdinalIgnoreCase))
            {
                patch = rel;
                found = true;
                break;
            }
        }
        if (!found)
            throw new LauncherException($"Found {latestTag} but no companion '{latestTag}-patch' release. Download the full {latestTag} pack manually to upgrade.");

        string? url = null, assetName = null, sha256 = "";
        long size = 0;
        foreach (var asset in patch.GetProperty("assets").EnumerateArray())
        {
            var name = Str(asset, "name");
            if (!name.EndsWith(".zip", StringComparison.OrdinalIgnoreCase)) continue;
            // Prefer an asset whose name mentions 'patch'.
            if (url == null || name.Contains("patch", StringComparison.OrdinalIgnoreCase))
            {
                url = Str(asset, "browser_download_url");
                assetName = name;
                size = asset.TryGetProperty("size", out var s) && s.ValueKind == JsonValueKind.Number ? s.GetInt64() : 0;
                sha256 = Str(asset, "sha256");
            }
        }
        if (url == null)
            throw new LauncherException($"The {latestTag}-patch release has no .zip asset attached. Cannot auto-update.");

        log($"Patch download: {assetName} ({size / (1024.0 * 1024.0):0.0} MB)");

        if (string.IsNullOrEmpty(sha256))
            log("[warn] This release was published without a checksum; only its size can be checked.");

        // Download and check the patch BEFORE stopping anything: a failed or damaged
        // download leaves the running server and the install exactly as they were.
        var workDir = Path.Combine(_paths.DownloadsDir, "patch-" + latestTag);
        Downloads.TryDeleteDir(workDir);
        Directory.CreateDirectory(workDir);
        var zipPath = Path.Combine(workDir, "patch.zip");
        try
        {
            log("Downloading patch ...");
            await Downloads.DownloadVerifiedAsync(url, zipPath, size, sha256, progress);
            log($"Downloaded {new FileInfo(zipPath).Length / (1024.0 * 1024.0):0.0} MB" +
                (string.IsNullOrEmpty(sha256) ? "." : ", checksum OK."));

            var extractDir = Path.Combine(workDir, "extract");
            Directory.CreateDirectory(extractDir);
            log("Extracting ...");
            Platform.ExtractZip(zipPath, extractDir);

            log("Stopping the server before applying files ...");
            stopServers();

            log($"Applying files to {_paths.DistDir} ...");
            Overlay(extractDir, _paths.DistDir, top: true);

            File.WriteAllText(_paths.VersionPath, latestTag);
            log($"Updated to {latestTag}. Press Play to run the updated build.");
        }
        finally
        {
            Downloads.TryDeleteDir(workDir);
        }
    }

    // Merge the extracted tree onto the install, overwriting changed files and
    // leaving everything else (the database, untouched configs) alone. Never
    // copies a 'mariadb' folder, and drops the patch's own readme. The launcher
    // (LivingWorldLauncher\, or a root LivingWorld.exe) is never part of a patch:
    // it updates itself through its own feed.
    private static void Overlay(string src, string dst, bool top = false)
    {
        var runningExe = Environment.ProcessPath;

        Directory.CreateDirectory(dst);
        foreach (var dir in Directory.GetDirectories(src))
        {
            var name = Path.GetFileName(dir);
            if (name.Equals("mariadb", StringComparison.OrdinalIgnoreCase)) continue;
            if (top && name.Equals(LauncherPaths.AppFolderName, StringComparison.OrdinalIgnoreCase)) continue;
            Overlay(dir, Path.Combine(dst, name));
        }
        foreach (var file in Directory.GetFiles(src))
        {
            var name = Path.GetFileName(file);
            if (name.Equals("PATCH-README.txt", StringComparison.OrdinalIgnoreCase)) continue;
            if (top && name.Equals(LauncherPaths.ExeName, StringComparison.OrdinalIgnoreCase)) continue;
            var target = Path.Combine(dst, name);
            if (runningExe != null &&
                string.Equals(Path.GetFullPath(target), Path.GetFullPath(runningExe), StringComparison.OrdinalIgnoreCase))
                continue;
            File.Copy(file, target, overwrite: true);
            if (name.EndsWith(".sh", StringComparison.OrdinalIgnoreCase)) Platform.MakeExecutable(target);
        }
    }

    // ---- version helpers (port of Get-BaseVersion / Compare-BaseVersion) ----

    public static string BaseVersion(string tag)
    {
        var t = (tag ?? "").Trim();
        if (t.Length == 0) return "";
        if (t.StartsWith('v') || t.StartsWith('V')) t = t[1..];
        int dash = t.IndexOf('-');
        if (dash >= 0) t = t[..dash];
        return t;
    }

    public static int CompareBase(string a, string b)
    {
        var pa = a.Split('.');
        var pb = b.Split('.');
        int n = Math.Max(pa.Length, pb.Length);
        for (int i = 0; i < n; i++)
        {
            int ia = i < pa.Length && int.TryParse(pa[i], out var x) ? x : 0;
            int ib = i < pb.Length && int.TryParse(pb[i], out var y) ? y : 0;
            if (ia != ib) return ia < ib ? -1 : 1;
        }
        return 0;
    }

    private static string Str(JsonElement e, string prop) =>
        e.TryGetProperty(prop, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";

    private static bool Bool(JsonElement e, string prop) =>
        e.TryGetProperty(prop, out var v) && (v.ValueKind == JsonValueKind.True);
}
