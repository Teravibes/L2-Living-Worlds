using System;
using System.IO;
using System.Text.Json;

namespace LivingWorld.Core;

// The character being played right now, from game\presence.json. The game server
// rewrites that file every few seconds while someone is logged in; a file that says
// offline, is missing, or has not been touched for StaleMs means nobody is playing
// (or the server stopped without clearing it). Shared by Discord Rich Presence and
// the compact launcher view.
public sealed record PlayerPresence(string Name, int Level, string ClassName, long SinceMs)
{
    private const long StaleMs = 20000;

    public static string FilePath(LauncherPaths paths) => Path.Combine(paths.GameDir, "presence.json");

    // Returns the logged-in character, or null when nobody is playing. Never throws:
    // a half-written or unreadable file reads as nobody.
    public static PlayerPresence? Read(LauncherPaths paths)
    {
        try
        {
            var file = FilePath(paths);
            if (!File.Exists(file)) return null;
            using var doc = JsonDocument.Parse(File.ReadAllText(file));
            var root = doc.RootElement;
            if (!root.TryGetProperty("online", out var online) || !online.GetBoolean()) return null;
            long updated = root.TryGetProperty("updated", out var u) ? u.GetInt64() : 0;
            if (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - updated > StaleMs) return null;

            var name = root.TryGetProperty("name", out var n) ? n.GetString() ?? "" : "";
            int level = root.TryGetProperty("level", out var l) ? l.GetInt32() : 0;
            var cls = root.TryGetProperty("className", out var c) ? c.GetString() ?? "" : "";
            long since = root.TryGetProperty("since", out var s) ? s.GetInt64() : 0;
            return name.Length == 0 ? null : new PlayerPresence(name, level, cls, since);
        }
        catch
        {
            return null;
        }
    }

    // "Lv. 52 Bladedancer", without the class when the file has none.
    public string LevelAndClass => ("Lv. " + Level + " " + ClassName).Trim();

    // Play time since login, like "1h 12m" or "8m"; empty when the file has no login time.
    public string PlayTime
    {
        get
        {
            if (SinceMs <= 0) return "";
            var span = TimeSpan.FromMilliseconds(Math.Max(0, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - SinceMs));
            return span.TotalHours >= 1 ? $"{(int)span.TotalHours}h {span.Minutes}m" : $"{span.Minutes}m";
        }
    }
}
