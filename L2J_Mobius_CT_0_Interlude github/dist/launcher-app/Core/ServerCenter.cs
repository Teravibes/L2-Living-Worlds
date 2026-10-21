using System.Diagnostics;
using System.IO;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace LivingWorld.Core;

public sealed record ServerLogEntry(long At, string Level, string Message)
{
    public string Time => DateTimeOffset.FromUnixTimeMilliseconds(At).ToLocalTime().ToString("HH:mm:ss");

    public static ServerLogEntry? Parse(string line)
    {
        try
        {
            using var doc = JsonDocument.Parse(line);
            var root = doc.RootElement;
            long at = root.GetProperty("at").GetInt64();
            if (at < 0 || at > 253402300799999) return null;
            string level = root.GetProperty("level").GetString() ?? "INFO";
            string message = root.GetProperty("message").GetString() ?? "";
            return new(at, level, message);
        }
        catch (Exception ex) when (ex is JsonException or InvalidOperationException or KeyNotFoundException or FormatException)
        {
            return null;
        }
    }
}

public sealed record ServerMetrics(
    [property: JsonPropertyName("pid")] int Pid,
    [property: JsonPropertyName("startedMs")] long StartedMs,
    [property: JsonPropertyName("updated")] long Updated,
    [property: JsonPropertyName("ready")] bool Ready,
    [property: JsonPropertyName("uptimeMs")] long UptimeMs,
    [property: JsonPropertyName("heapUsed")] long HeapUsed,
    [property: JsonPropertyName("heapMax")] long HeapMax,
    [property: JsonPropertyName("players")] int? Players,
    [property: JsonPropertyName("livingBots")] int? LivingBots)
{
    public static ServerMetrics? Read(string directory)
    {
        try
        {
            string path = Path.Combine(directory, "log", "server-center.json");
            using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            if (file.Length > 4096) return null;
            var metrics = JsonSerializer.Deserialize<ServerMetrics>(file);
            long age = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - (metrics?.Updated ?? 0);
            if (metrics == null || age < -2000 || age > 10000 || metrics.UptimeMs < 0 ||
                metrics.UptimeMs > 3153600000000L || metrics.StartedMs <= 0 || metrics.StartedMs > 253402300799999 ||
                metrics.HeapUsed < 0 || metrics.HeapMax <= 0 || metrics.Players < 0 || metrics.LivingBots < 0) return null;
            // Reject stopped servers and reused PIDs, even when a previous file is still fresh.
            using var process = Process.GetProcessById(metrics.Pid);
            long start = new DateTimeOffset(process.StartTime.ToUniversalTime()).ToUnixTimeMilliseconds();
            return !process.HasExited && Math.Abs(start - metrics.StartedMs) < 2000 ? metrics : null;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or JsonException or
                                   ArgumentException or InvalidOperationException or System.ComponentModel.Win32Exception)
        {
            return null;
        }
    }
}

// Reads only a bounded tail, tolerates partial UTF-8/JSON lines and file rotation,
// and releases the file on every poll so the server can rotate it on Windows.
public sealed class ServerLogTail
{
    private const int ReadLimit = 512 * 1024;
    private readonly string _path;
    private long _offset;
    private DateTime _creation;
    private Decoder _decoder = Encoding.UTF8.GetDecoder();
    private readonly StringBuilder _partial = new();
    private bool _skipLine;
    public string? Error { get; private set; }

    public ServerLogTail(string directory) => _path = Path.Combine(directory, "log", "server-center.0.jsonl");

    public IReadOnlyList<ServerLogEntry> Read()
    {
        var entries = new List<ServerLogEntry>();
        try
        {
            using var file = new FileStream(_path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            DateTime creation = File.GetCreationTimeUtc(_path);
            if (_creation != creation || file.Length < _offset)
            {
                _creation = creation;
                _offset = Math.Max(0, file.Length - ReadLimit);
                _skipLine = _offset > 0;
                _partial.Clear();
                _decoder = Encoding.UTF8.GetDecoder();
            }
            file.Position = _offset;
            var bytes = new byte[(int)Math.Clamp(file.Length - _offset, 0, ReadLimit)];
            int count = file.Read(bytes, 0, bytes.Length);
            _offset += count;
            var chars = new char[Encoding.UTF8.GetMaxCharCount(count)];
            int charCount = _decoder.GetChars(bytes, 0, count, chars, 0, flush: false);
            for (int i = 0; i < charCount; i++)
            {
                if (chars[i] == '\n')
                {
                    if (!_skipLine && ServerLogEntry.Parse(_partial.ToString()) is { } entry) entries.Add(entry);
                    _partial.Clear();
                    _skipLine = false;
                }
                else if (!_skipLine)
                {
                    _partial.Append(chars[i]);
                    if (_partial.Length > 256 * 1024) { _partial.Clear(); _skipLine = true; }
                }
            }
            Error = null;
        }
        catch (FileNotFoundException) { Error = "Waiting for server logs. Start the servers from this launcher."; }
        catch (DirectoryNotFoundException) { Error = "Waiting for server logs. Start the servers from this launcher."; }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            Error = "Log file is temporarily unavailable. Retrying automatically.";
        }
        return entries;
    }
}

// Each service owns its own filters, pause snapshot and bounded live history.
public sealed class ServerLogView
{
    public const int Capacity = 2000;
    private readonly List<ServerLogEntry> _live = new();
    private List<ServerLogEntry>? _frozen;
    private long _received;
    private long _pausedAt;
    public string Search { get; set; } = "";
    public string Level { get; set; } = "ALL";
    public bool Paused => _frozen != null;
    public long Pending => Paused ? _received - _pausedAt : 0;

    public void Append(IEnumerable<ServerLogEntry> entries)
    {
        foreach (var entry in entries) { _live.Add(entry); _received++; }
        if (_live.Count > Capacity) _live.RemoveRange(0, _live.Count - Capacity);
    }

    public void TogglePause()
    {
        if (Paused) _frozen = null;
        else { _frozen = new(_live); _pausedAt = _received; }
    }

    public IReadOnlyList<ServerLogEntry> Visible() => (_frozen ?? _live)
        .Where(e => (Level == "ALL" || e.Level == Level) && e.Message.Contains(Search, StringComparison.OrdinalIgnoreCase))
        .ToArray();
}
