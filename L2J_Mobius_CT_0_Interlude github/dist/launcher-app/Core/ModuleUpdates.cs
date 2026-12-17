using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading.Tasks;

namespace LivingWorld.Core;

// One module as the live module catalog lists it. The catalog is modules/catalog.json on the
// update storage, written by tools/publish_module.sh in the modules repository: every
// published module carries its download link, size and SHA-256.
public sealed record CatalogModule(
    string Id, string Folder, string Name, string Version,
    string Download, long Size, string Sha256, string Readme);

// Compares the installed modules with the live module catalog and installs a newer
// published version of one module. Only modules the player added are checked: core modules
// ship with the server files and update with the server patch.
public static class ModuleUpdates
{
    public static string CatalogUrl => Updater.UpdateBase + "/modules/catalog.json";

    // The website page of a module, for the "what changed" link.
    public const string SiteModulesPage = "https://livingworlds.pages.dev/modules.html";

    public static async Task<List<CatalogModule>> FetchCatalogAsync()
        => ParseCatalog(await Downloads.GetStringAsync(CatalogUrl));

    public static List<CatalogModule> ParseCatalog(string json)
    {
        var list = new List<CatalogModule>();
        using var doc = JsonDocument.Parse(json);
        if (doc.RootElement.ValueKind != JsonValueKind.Array)
            throw new LauncherException("The module catalog is not a list.");

        foreach (var e in doc.RootElement.EnumerateArray())
        {
            if (e.ValueKind != JsonValueKind.Object) continue;
            var id = Str(e, "id");
            if (id.Length == 0) continue;
            var folder = Str(e, "folder");
            list.Add(new CatalogModule(
                id, folder.Length > 0 ? folder : id, Str(e, "name"), Str(e, "version"),
                Str(e, "download"), Long(e, "size"), Str(e, "sha256"), Str(e, "readme")));
        }
        return list;
    }

    // Installed module id -> the newer published version. A module counts only when it is
    // valid, is not a core module, the catalog has a checked download for it, and the
    // published version is higher than the installed one.
    public static Dictionary<string, CatalogModule> FindUpdates(IEnumerable<ModuleInfo> installed, IEnumerable<CatalogModule> catalog)
    {
        var byId = new Dictionary<string, CatalogModule>(StringComparer.OrdinalIgnoreCase);
        foreach (var c in catalog)
            byId.TryAdd(c.Id, c);

        var found = new Dictionary<string, CatalogModule>(StringComparer.OrdinalIgnoreCase);
        foreach (var m in installed)
        {
            if (!m.Valid || m.Core) continue;
            if (!byId.TryGetValue(m.Id, out var c)) continue;
            if (!IsInstallable(c)) continue;
            if (!string.Equals(c.Folder, Path.GetFileName(m.Directory), StringComparison.OrdinalIgnoreCase)) continue;
            if (IsNewer(c.Version, m.Version))
                found[m.Id] = c;
        }
        return found;
    }

    public static bool IsInstallable(CatalogModule c)
        => c.Version.Length > 0 && c.Download.StartsWith("https://", StringComparison.OrdinalIgnoreCase) && c.Sha256.Length == 64;

    // Number by number, so 1.10.0 is newer than 1.9.0. An installed module with no version
    // is older than any published one.
    public static bool IsNewer(string published, string installed)
    {
        var p = Updater.BaseVersion(published);
        if (p.Length == 0) return false;
        var i = Updater.BaseVersion(installed);
        return i.Length == 0 || Updater.CompareBase(p, i) > 0;
    }

    // True while a server may hold the module files open. The game server reads and
    // compiles module scripts at start, so an update waits until it is stopped.
    public static bool ServerRunning(LauncherPaths paths)
        => Ports.IsListening(Ports.Game) || Ports.IsListening(Ports.Login)
           || ProcessRegistry.RunningConflict(paths.RegistryPath) != null;

    // Where the folder of the replaced version is kept, outside game\modules so the server
    // never loads it. Only the newest backup per module is kept, in a folder named after it.
    public static string BackupRoot(LauncherPaths paths) => Path.Combine(paths.LauncherDir, "module-backups");

    // Downloads, checks and installs the published version of one module. The steps:
    // download and check size and SHA-256; unpack into the downloads folder and check the
    // unpacked folder is this module at the published version; carry the player's settings
    // into the new config files; move the old folder to the backup and the new one in. If
    // the swap fails, the old folder is put back. Returns the backup folder.
    public static async Task<string> InstallAsync(LauncherPaths paths, ModuleInfo module, CatalogModule entry,
                                                  IProgress<double> progress, Action<string> log)
    {
        if (!IsInstallable(entry))
            throw new LauncherException($"{module.Name} has no checked download in the module catalog.");
        if (ServerRunning(paths))
            throw new LauncherException("Stop the server first. It keeps module files open while it runs.");

        var target = Path.GetFullPath(module.Directory);
        var modulesRoot = Path.GetFullPath(paths.ModulesDir);
        if (!string.Equals(Path.GetDirectoryName(target), modulesRoot.TrimEnd(Path.DirectorySeparatorChar), StringComparison.OrdinalIgnoreCase))
            throw new LauncherException("Refusing to update a folder outside game\\modules.");

        var zip = Path.Combine(paths.DownloadsDir, "modules", $"{entry.Id}-{entry.Version}.zip");
        log($"Downloading {entry.Name} {entry.Version} ...");
        await Downloads.DownloadVerifiedAsync(entry.Download, zip, entry.Size, entry.Sha256, progress);
        try
        {
            return await InstallZipAsync(paths, module, entry, zip, log);
        }
        finally
        {
            Downloads.TryDelete(zip);
        }
    }

    // The install half of InstallAsync, from a zip that was already downloaded and checked.
    public static async Task<string> InstallZipAsync(LauncherPaths paths, ModuleInfo module, CatalogModule entry,
                                                     string zip, Action<string> log)
    {
        var target = Path.GetFullPath(module.Directory);
        var unpack = Path.Combine(paths.DownloadsDir, "modules", $"{entry.Id}-{entry.Version}");
        Downloads.TryDeleteDir(unpack);

        string fresh;
        try
        {
            await Task.Run(() => ZipFile.ExtractToDirectory(zip, unpack, overwriteFiles: true));
            fresh = Path.Combine(unpack, entry.Folder);
            CheckUnpacked(fresh, module, entry);
            var carried = await Task.Run(() => CarrySettings(module.Directory, fresh));
            if (carried > 0)
                log($"Kept {carried} of your settings in the new version.");
        }
        catch
        {
            Downloads.TryDeleteDir(unpack);
            throw;
        }

        // The replaced version goes to module-backups\<folder>\<version>; an older backup of
        // the same module is dropped first.
        var backupDir = Path.Combine(BackupRoot(paths), entry.Folder);
        var backup = Path.Combine(backupDir, Safe(module.Version));
        try
        {
            Downloads.TryDeleteDir(backupDir);
            Directory.CreateDirectory(backupDir);
            Directory.Move(target, backup);
            try
            {
                Directory.Move(fresh, target);
            }
            catch
            {
                if (!Directory.Exists(target) && Directory.Exists(backup))
                    Directory.Move(backup, target);
                throw;
            }
        }
        finally
        {
            Downloads.TryDeleteDir(unpack);
        }

        log($"{entry.Name} updated from {Coalesce(module.Version, "?")} to {entry.Version}. The old version is kept in {backup}.");
        return backup;
    }

    // The zip must hold exactly this module, at the published version.
    private static void CheckUnpacked(string fresh, ModuleInfo module, CatalogModule entry)
    {
        var manifest = Path.Combine(fresh, "module.json");
        if (!File.Exists(manifest))
            throw new LauncherException($"The download of {entry.Name} has no {entry.Folder}\\module.json. Nothing was changed.");

        using var doc = JsonDocument.Parse(File.ReadAllText(manifest));
        var id = Str(doc.RootElement, "id");
        var version = Str(doc.RootElement, "version");
        if (!string.Equals(id, module.Id, StringComparison.Ordinal))
            throw new LauncherException($"The download is module '{id}', not '{module.Id}'. Nothing was changed.");
        if (!string.Equals(version, entry.Version, StringComparison.Ordinal))
            throw new LauncherException($"The download is version {version}, the catalog says {entry.Version}. Nothing was changed.");
    }

    // Carries the player's settings from the installed version's config folder into the new
    // one. In every .ini both versions have, each key the old file also sets takes the old
    // value; the new file's comments, order and new keys stay as the new version ships them.
    // A config file only the old version has (one the player added) is copied over.
    // Returns the number of values that differed from the new file and were carried.
    public static int CarrySettings(string oldDir, string newDir)
    {
        var oldConfig = Path.Combine(oldDir, "config");
        var newConfig = Path.Combine(newDir, "config");
        if (!Directory.Exists(oldConfig))
            return 0;

        int carried = 0;
        foreach (var oldFile in Directory.GetFiles(oldConfig, "*", SearchOption.AllDirectories))
        {
            var rel = Path.GetRelativePath(oldConfig, oldFile);
            var newFile = Path.Combine(newConfig, rel);
            if (!File.Exists(newFile))
            {
                Directory.CreateDirectory(Path.GetDirectoryName(newFile)!);
                File.Copy(oldFile, newFile);
                continue;
            }
            if (!oldFile.EndsWith(".ini", StringComparison.OrdinalIgnoreCase))
                continue;

            var merged = MergeIni(File.ReadAllLines(oldFile), File.ReadAllLines(newFile), out var changed);
            if (changed > 0)
            {
                File.WriteAllLines(newFile, merged, new UTF8Encoding(false));
                carried += changed;
            }
        }
        return carried;
    }

    // Lines of the new file with the old file's values put in for every key both set.
    // A section header ([name]) scopes the keys, for module ini files that use sections.
    public static List<string> MergeIni(IList<string> oldLines, IList<string> newLines, out int changed)
    {
        var oldValues = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var section = "";
        foreach (var raw in oldLines)
        {
            if (TrySection(raw, out var s)) { section = s; continue; }
            if (TryKeyValue(raw, out var key, out var value, out _, out _))
                oldValues[section + "\u0001" + key] = value;
        }

        changed = 0;
        section = "";
        var result = new List<string>(newLines.Count);
        foreach (var raw in newLines)
        {
            if (TrySection(raw, out var s)) { section = s; result.Add(raw); continue; }
            if (TryKeyValue(raw, out var key, out var value, out var head, out var tail)
                && oldValues.TryGetValue(section + "\u0001" + key, out var old)
                && !string.Equals(old, value, StringComparison.Ordinal))
            {
                result.Add(head + old + tail);
                changed++;
                continue;
            }
            result.Add(raw);
        }
        return result;
    }

    private static bool TrySection(string raw, out string section)
    {
        var t = raw.Trim();
        if (t.Length > 2 && t[0] == '[' && t[^1] == ']')
        {
            section = t[1..^1].Trim();
            return true;
        }
        section = "";
        return false;
    }

    // key = value, with head being everything up to the value and tail the spaces after it.
    // Comment lines (# or ;) are not settings.
    private static bool TryKeyValue(string raw, out string key, out string value, out string head, out string tail)
    {
        key = value = head = tail = "";
        var t = raw.TrimStart();
        if (t.Length == 0 || t[0] == '#' || t[0] == ';')
            return false;
        int eq = raw.IndexOf('=');
        if (eq <= 0)
            return false;
        key = raw[..eq].Trim();
        if (key.Length == 0)
            return false;

        int start = eq + 1;
        while (start < raw.Length && (raw[start] == ' ' || raw[start] == '\t')) start++;
        // A trailing " # comment" is not part of the value (as in ModuleSettingsFile), so the
        // new version's comment stays and only the value is carried.
        int end = raw.Length;
        var m = InlineComment.Match(raw, start);
        if (m.Success) end = m.Index;
        while (end > start && (raw[end - 1] == ' ' || raw[end - 1] == '\t')) end--;
        head = raw[..start];
        value = raw[start..end];
        tail = raw[end..];
        return true;
    }

    private static readonly Regex InlineComment = new(@"\s+#.*$", RegexOptions.Compiled);

    private static string Safe(string version)
    {
        var v = string.Concat((version ?? "").Where(ch => char.IsLetterOrDigit(ch) || ch == '.' || ch == '-'));
        return v.Length == 0 ? "unknown" : v;
    }

    private static string Coalesce(string a, string b) => string.IsNullOrEmpty(a) ? b : a;

    private static string Str(JsonElement obj, string key)
        => obj.ValueKind == JsonValueKind.Object && obj.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.String
            ? v.GetString() ?? ""
            : "";

    private static long Long(JsonElement obj, string key)
        => obj.ValueKind == JsonValueKind.Object && obj.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var n)
            ? n
            : 0;
}
