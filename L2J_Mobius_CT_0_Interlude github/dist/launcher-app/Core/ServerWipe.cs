using System;
using System.IO;

namespace LivingWorld.Core;

// Wipe server: the files outside the database that hold world progress. The
// database itself is dropped by Database.DropDatabase. Settings, configs and
// modules are never touched.
public static class ServerWipe
{
    // Living Population keeps its town stock, raid timers and open orders next to
    // its monitor snapshot in game\log (LivingPopulation*.json / .txt). Left behind,
    // a fresh world would inherit them. The brain memory is what the chat bots
    // remember about the players; it is cleared only when asked.
    public static void RemoveRuntimeFiles(LauncherPaths paths, bool brainMemory, Action<string> log)
    {
        var logDir = Path.Combine(paths.GameDir, "log");
        if (Directory.Exists(logDir))
        {
            foreach (var file in Directory.GetFiles(logDir, "LivingPopulation*"))
                Delete(file, log);
        }
        Delete(Path.Combine(paths.GameDir, "presence.json"), log);
        if (brainMemory)
            Delete(paths.BrainMemoryFile, log);
    }

    private static void Delete(string file, Action<string> log)
    {
        if (!File.Exists(file)) return;
        try
        {
            File.Delete(file);
            log("Removed " + Path.GetFileName(file));
        }
        catch (Exception ex)
        {
            log("[warn] could not remove " + file + ": " + ex.Message);
        }
    }
}
