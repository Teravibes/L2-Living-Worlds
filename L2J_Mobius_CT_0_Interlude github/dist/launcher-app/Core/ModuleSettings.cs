using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace LivingWorld.Core;

// One "Key = Value" line of a module's .ini file, with the comment written above it.
public sealed class ModuleSetting
{
    public int LineIndex { get; init; }
    public string Key { get; init; } = "";
    public string Value { get; set; } = "";
    public string OriginalValue { get; init; } = "";
    // The comment block right above the line (no blank line between), without the # or ; marks.
    public string Help { get; init; } = "";
    // A comment after the value on the same line ("Q00001 = True  # Letters of Love"), kept as written.
    public string InlineComment { get; init; } = "";
    // The comment block that stands on its own above this setting (a blank line after it), shown as a heading.
    public string Heading { get; init; } = "";

    public bool IsBool => ModuleSettingsFile.IsBoolText(OriginalValue);
    public bool IsInteger => long.TryParse(OriginalValue, NumberStyles.Integer, CultureInfo.InvariantCulture, out _);
    public bool IsDecimal => !IsInteger && double.TryParse(OriginalValue, NumberStyles.Float, CultureInfo.InvariantCulture, out _);
    public bool Changed => !string.Equals(Value, OriginalValue, StringComparison.Ordinal);

    // Empty when the value is acceptable, otherwise why not. A setting that held a
    // number must keep holding one, so a typo cannot stop the server from reading it.
    public string Problem()
    {
        var v = Value.Trim();
        if (IsInteger && !long.TryParse(v, NumberStyles.Integer, CultureInfo.InvariantCulture, out _))
            return "needs a whole number";
        if (IsDecimal && !double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out _))
            return "needs a number (use a dot for decimals)";
        if (v.Contains('\n') || v.Contains('\r'))
            return "must stay on one line";
        return "";
    }
}

// Reads a module's flat, section-less .ini file (the shape the game server's
// ConfigReader reads) into settings with their help text, and writes changed
// values back in place. Every other line (comments, blank lines, spacing before
// the value, inline comments) is kept exactly as it was.
public sealed class ModuleSettingsFile
{
    private static readonly Regex InlineComment = new(@"\s+#.*$", RegexOptions.Compiled);

    public string Path { get; }
    public List<ModuleSetting> Settings { get; } = new();
    private readonly List<string> _lines;
    private readonly DateTime _loadedWriteTime;

    private ModuleSettingsFile(string path, List<string> lines)
    {
        Path = path;
        _lines = lines;
        _loadedWriteTime = File.GetLastWriteTimeUtc(path);
    }

    public static bool IsBoolText(string value)
    {
        var v = value.Trim();
        return v.Equals("true", StringComparison.OrdinalIgnoreCase) || v.Equals("false", StringComparison.OrdinalIgnoreCase);
    }

    public static ModuleSettingsFile Load(string path)
    {
        var file = new ModuleSettingsFile(path, File.ReadAllLines(path).ToList());
        file.Parse();
        return file;
    }

    private void Parse()
    {
        var comments = new List<string>();
        string heading = "";
        for (int i = 0; i < _lines.Count; i++)
        {
            var trimmed = _lines[i].Trim();
            if (trimmed.Length == 0)
            {
                // A comment block followed by a blank line belongs to no single setting:
                // it introduces the settings below it.
                if (comments.Count > 0)
                    heading = Join(comments);
                comments.Clear();
                continue;
            }
            if (trimmed[0] == '#' || trimmed[0] == ';')
            {
                comments.Add(trimmed.TrimStart('#', ';').Trim());
                continue;
            }

            int eq = trimmed.IndexOf('=');
            if (eq <= 0)
            {
                comments.Clear();
                continue;
            }

            var key = trimmed[..eq].Trim();
            var raw = trimmed[(eq + 1)..].Trim();
            var inline = "";
            var m = InlineComment.Match(raw);
            if (m.Success)
            {
                inline = m.Value.Trim();
                raw = raw[..m.Index].TrimEnd();
            }

            Settings.Add(new ModuleSetting
            {
                LineIndex = i,
                Key = key,
                Value = raw,
                OriginalValue = raw,
                Help = Join(comments),
                InlineComment = inline.TrimStart('#').Trim(),
                Heading = heading
            });
            comments.Clear();
            heading = "";
        }
    }

    private static string Join(List<string> comments)
    {
        // Keep paragraph breaks (an empty "#" line), join the rest into flowing text.
        var sb = new StringBuilder();
        foreach (var c in comments)
        {
            if (c.Length == 0) { if (sb.Length > 0) sb.Append("\n\n"); continue; }
            if (sb.Length > 0 && sb[^1] != '\n') sb.Append(' ');
            sb.Append(c);
        }
        return sb.ToString().Trim();
    }

    public bool HasChanges => Settings.Any(s => s.Changed);

    // True when something else (Notepad, the Enable switch, the config editor) wrote
    // the file after it was loaded here, so a save would undo that change.
    public bool ChangedOnDisk => File.Exists(Path) && File.GetLastWriteTimeUtc(Path) != _loadedWriteTime;

    public void Save()
    {
        foreach (var s in Settings.Where(s => s.Changed))
        {
            var line = _lines[s.LineIndex];
            int eq = line.IndexOf('=');
            // Keep the key, the spacing around '=' and any inline comment exactly as written.
            var afterEq = line[(eq + 1)..];
            var gap = afterEq[..(afterEq.Length - afterEq.TrimStart().Length)];
            var rest = afterEq.TrimStart();
            var m = InlineComment.Match(rest);
            var tail = "";
            if (m.Success)
            {
                var valuePart = rest[..m.Index];
                tail = rest[valuePart.TrimEnd().Length..];
            }
            _lines[s.LineIndex] = line[..(eq + 1)] + gap + s.Value.Trim() + tail;
        }

        var tmp = Path + ".tmp";
        File.WriteAllLines(tmp, _lines, new UTF8Encoding(false));
        File.Copy(tmp, Path, true);
        File.Delete(tmp);
    }

    // The .ini files a module keeps in its config folder, module.ini first.
    public static List<string> FilesOf(string moduleDir)
    {
        var dir = System.IO.Path.Combine(moduleDir, "config");
        if (!Directory.Exists(dir))
            return new List<string>();
        return Directory.GetFiles(dir, "*.ini")
            .OrderBy(f => System.IO.Path.GetFileName(f).Equals("module.ini", StringComparison.OrdinalIgnoreCase) ? 0 : 1)
            .ThenBy(f => System.IO.Path.GetFileName(f), StringComparer.OrdinalIgnoreCase)
            .ToList();
    }
}
