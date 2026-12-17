using LivingWorld.Core;

// Checks for the launcher's module update logic. Exits 1 on the first failed check.
int failed = 0;
void Check(bool ok, string what)
{
    Console.WriteLine((ok ? "ok   " : "FAIL ") + what);
    if (!ok) failed++;
}

// ---- version compare ----
Check(ModuleUpdates.IsNewer("1.10.0", "1.9.0"), "1.10.0 is newer than 1.9.0");
Check(!ModuleUpdates.IsNewer("1.2.0", "1.2.0"), "same version is not newer");
Check(!ModuleUpdates.IsNewer("1.1.9", "1.2.0"), "older published version is not newer");
Check(ModuleUpdates.IsNewer("1.0.1", ""), "installed module without a version takes any published one");
Check(!ModuleUpdates.IsNewer("", "1.0.0"), "published entry without a version is never newer");

// ---- catalog parse ----
var sha = new string('a', 64);
var catalog = ModuleUpdates.ParseCatalog($$"""
[
  {"id":"shop","folder":"shop","name":"Pocket Shop","version":"1.0.3","download":"https://updates.example/modules/shop/shop-1.0.3.zip","size":123,"sha256":"{{sha}}"},
  {"id":"taming","folder":"taming","name":"Taming","version":"1.0.1"},
  {"id":"living-population","name":"Core one","version":"9.9.9","download":"https://x/y.zip","sha256":"{{sha}}"},
  {"id":"old","name":"Old","version":"0.1.0","download":"https://x/old.zip","sha256":"{{sha}}"},
  {"name":"no id"}
]
""");
Check(catalog.Count == 4, "entries without an id are skipped");
Check(catalog[0].Size == 123 && catalog[0].Sha256 == sha, "size and sha256 read");
Check(catalog[2].Folder == "living-population", "folder defaults to the id");

// ---- which installed modules have an update ----
var root = Path.Combine(Path.GetTempPath(), "lw-module-tests-" + Guid.NewGuid().ToString("N"));
ModuleInfo Mod(string id, string version, bool core = false, bool valid = true) => new()
{
    Id = id, Name = id, Version = version, Directory = Path.Combine(root, id), Core = core, Valid = valid
};
var installed = new List<ModuleInfo>
{
    Mod("shop", "1.0.2"),                     // update
    Mod("taming", "1.0.0"),                   // published entry has no download: no button
    Mod("living-population", "1.0.0", core: true), // core: updates with the server patch
    Mod("old", "0.1.0"),                      // up to date
    Mod("mine", "1.0.0"),                     // not in the catalog
};
var updates = ModuleUpdates.FindUpdates(installed, catalog);
Check(updates.Count == 1 && updates.ContainsKey("shop"), "only the user module with a newer checked download counts");
Check(!ModuleUpdates.FindUpdates(new[] { Mod("shop", "1.0.2", valid: false) }, catalog).Any(), "invalid module gets no update");

// ---- ini merge ----
var oldIni = new[]
{
    "# Pocket shop",
    "Enabled = True",
    "Price = 500   # adena",
    "Removed = 1",
    "[extra]",
    "Rate = 2",
};
var newIni = new[]
{
    "# Pocket shop, new comment",
    "Enabled = False",
    "Price = 100   # adena per item",
    "NewKey = 7",
    "[extra]",
    "Rate = 1",
};
var merged = ModuleUpdates.MergeIni(oldIni, newIni, out var changed);
Check(changed == 3, "three values carried (got " + changed + ")");
Check(merged[1] == "Enabled = True", "Enabled switch kept");
Check(merged[2] == "Price = 500   # adena per item", "value kept, new inline comment kept: " + merged[2]);
Check(merged[3] == "NewKey = 7", "new key keeps its default");
Check(merged[5] == "Rate = 2", "sectioned key carried");
Check(!merged.Any(l => l.StartsWith("Removed")), "key the new version dropped is not added back");
Check(merged[0] == "# Pocket shop, new comment", "new comments kept");

// ---- settings carry-over between folders ----
var oldDir = Path.Combine(root, "old-version");
var newDir = Path.Combine(root, "new-version");
Directory.CreateDirectory(Path.Combine(oldDir, "config"));
Directory.CreateDirectory(Path.Combine(newDir, "config"));
File.WriteAllLines(Path.Combine(oldDir, "config", "module.ini"), oldIni);
File.WriteAllLines(Path.Combine(newDir, "config", "module.ini"), newIni);
File.WriteAllText(Path.Combine(oldDir, "config", "my-list.txt"), "player file");
int carried = ModuleUpdates.CarrySettings(oldDir, newDir);
Check(carried == 3, "carry reports three values");
Check(File.ReadAllLines(Path.Combine(newDir, "config", "module.ini"))[1] == "Enabled = True", "module.ini written with the player's values");
Check(File.ReadAllText(Path.Combine(newDir, "config", "my-list.txt")) == "player file", "config file only the old version had is copied");
Check(ModuleUpdates.CarrySettings(Path.Combine(root, "missing"), newDir) == 0, "no old config folder carries nothing");

// ---- install from a checked zip: swap, settings kept, backup, wrong zip refused ----
var dist = Path.Combine(root, "dist");
var paths = new LauncherPaths(dist);
var shopDir = Path.Combine(paths.ModulesDir, "shop");
Directory.CreateDirectory(Path.Combine(shopDir, "config"));
File.WriteAllText(Path.Combine(shopDir, "module.json"), """{"id":"shop","name":"Pocket Shop","version":"1.0.2"}""");
File.WriteAllLines(Path.Combine(shopDir, "config", "module.ini"), new[] { "Enabled = True", "Price = 500" });
File.WriteAllText(Path.Combine(shopDir, "old-only.java"), "class Gone {}");

string MakeZip(string name, string json)
{
    var src = Path.Combine(root, "zipsrc-" + name);
    Directory.CreateDirectory(Path.Combine(src, "shop", "config"));
    File.WriteAllText(Path.Combine(src, "shop", "module.json"), json);
    File.WriteAllLines(Path.Combine(src, "shop", "config", "module.ini"), new[] { "# new", "Enabled = False", "Price = 100", "Fresh = 1" });
    var zip = Path.Combine(root, name + ".zip");
    System.IO.Compression.ZipFile.CreateFromDirectory(src, zip);
    return zip;
}
var shopInfo = new Modules(paths).Scan().Single(m => m.Id == "shop");
var entry = catalog[0];

var wrong = MakeZip("wrong", """{"id":"shop","version":"1.0.9"}""");
var refused = false;
try { await ModuleUpdates.InstallZipAsync(paths, shopInfo, entry, wrong, _ => { }); }
catch (LauncherException) { refused = true; }
Check(refused, "zip with another version than the catalog is refused");
Check(File.ReadAllText(Path.Combine(shopDir, "module.json")).Contains("1.0.2"), "refused zip leaves the installed module alone");

var good = MakeZip("good", """{"id":"shop","name":"Pocket Shop","version":"1.0.3"}""");
var backup = await ModuleUpdates.InstallZipAsync(paths, shopInfo, entry, good, _ => { });
var after = new Modules(paths).Scan().Single(m => m.Id == "shop");
Check(after.Version == "1.0.3", "module folder now holds 1.0.3");
Check(after.Enabled, "module stays enabled");
var ini = File.ReadAllLines(Path.Combine(shopDir, "config", "module.ini"));
Check(ini.Contains("Price = 500") && ini.Contains("Fresh = 1") && ini[0] == "# new", "settings kept, new key and comments from the new version");
Check(!File.Exists(Path.Combine(shopDir, "old-only.java")), "files the new version dropped are gone");
Check(File.Exists(Path.Combine(backup, "old-only.java")) && backup.StartsWith(ModuleUpdates.BackupRoot(paths)), "old version kept in the backup folder");
Check(!Directory.Exists(Path.Combine(paths.DownloadsDir, "modules", "shop-1.0.3")), "unpack folder cleaned up");
Check(!ModuleUpdates.FindUpdates(new Modules(paths).Scan(), catalog).Any(), "no update left after installing");

Directory.Delete(root, true);
Console.WriteLine(failed == 0 ? "All launcher module checks passed." : failed + " check(s) failed.");
return failed == 0 ? 0 : 1;
