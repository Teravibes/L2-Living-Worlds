using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Text.Json;

namespace LivingWorld.Core;

public sealed class ProcessRecord
{
    public string Role { get; set; } = "";
    public int Id { get; set; }
    public string StartTicks { get; set; } = "";
    public string ProcessName { get; set; } = "";
    public string Marker { get; set; } = "";
}

// A record of the processes THIS launcher started, so Stop only ever kills its
// own processes. A PID alone is not enough (Windows reuses them), so each record
// also carries the process start time and image name; both must still match
// before a process is terminated. Port of the .processes.json logic shared by
// launcher.ps1 and stop.ps1, and interoperable with them (same file, same shape).
public sealed class ProcessRegistry
{
    private readonly string _path;
    private readonly List<ProcessRecord> _records = new();

    private static readonly JsonSerializerOptions JsonOpts = new() { WriteIndented = true };

    public ProcessRegistry(string path) => _path = path;

    public void Register(string role, Process process, string marker)
    {
        System.Threading.Thread.Sleep(100);
        process.Refresh();
        if (process.HasExited)
            throw new LauncherException($"{role} exited immediately after launch.");

        _records.Add(new ProcessRecord
        {
            Role = role,
            Id = process.Id,
            StartTicks = SafeStartTicks(process),
            ProcessName = process.ProcessName,
            Marker = marker
        });
        Save();
    }

    private void Save()
    {
        var tmp = _path + ".tmp";
        File.WriteAllText(tmp, JsonSerializer.Serialize(_records, JsonOpts));
        File.Copy(tmp, _path, true);
        File.Delete(tmp);
    }

    public static List<ProcessRecord> Load(string path)
    {
        if (!File.Exists(path)) return new();
        return JsonSerializer.Deserialize<List<ProcessRecord>>(File.ReadAllText(path)) ?? new();
    }

    // If a previously recorded server is still alive (same PID, start time and
    // image name), report it so the caller can refuse to start a second copy.
    // Clears a stale registry as a side effect. Mirrors Assert-NoManagedProcesses.
    public static string? RunningConflict(string path)
    {
        if (!File.Exists(path)) return null;

        List<ProcessRecord> records;
        try { records = Load(path); }
        catch { return $"Process registry is unreadable: {path}. Remove it before starting."; }

        foreach (var r in records)
        {
            if (IsAlive(r))
                return $"{r.Role} is already running (PID {r.Id}). Stop the server first.";
        }

        try { File.Delete(path); } catch { /* best effort */ }
        return null;
    }

    public static bool IsAlive(ProcessRecord r)
    {
        try
        {
            var p = Process.GetProcessById(r.Id);
            // On Linux the launcher starts a server through sh and setsid, which exec into the
            // real program under the same PID, so the name recorded a moment after the start can
            // be "sh" or "setsid". The kernel start time stays the same across exec and, with the
            // PID, still identifies the process, so Linux compares only that.
            if (!Platform.IsWindows) return r.StartTicks.Length > 0 && SafeStartTicks(p) == r.StartTicks;
            return SafeStartTicks(p) == r.StartTicks && p.ProcessName == r.ProcessName;
        }
        catch { return false; }
    }

    private static string SafeStartTicks(Process p)
    {
        if (!Platform.IsWindows) return LinuxStartTime(p.Id);
        try { return p.StartTime.ToUniversalTime().Ticks.ToString(); }
        catch { return ""; }
    }

    // Linux: .NET works out Process.StartTime from the boot time each launcher run, so the value
    // moves by a few microseconds between runs and could not be matched after a restart. The
    // kernel's own start time (field 22 of /proc/<pid>/stat, clock ticks since boot) never moves.
    private static string LinuxStartTime(int pid)
    {
        try
        {
            var stat = File.ReadAllText($"/proc/{pid}/stat");
            var fields = stat[(stat.LastIndexOf(')') + 2)..].Split(' ');
            return "proc:" + fields[19]; // fields[0] is field 3 (state)
        }
        catch { return ""; }
    }
}
