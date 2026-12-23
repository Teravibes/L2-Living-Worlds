using System;
using System.Diagnostics;
using System.IO;
using System.Threading.Tasks;

namespace LivingWorld.Core;

// The bridge moves an older install to the folder launcher. Older launchers can only replace one
// LivingWorld.exe at the install root, so the switch-over release ships this same code as a single
// self-contained file under that name. When it starts from the root it:
//   1. downloads the launcher folder from launcher.json and checks its SHA-256,
//   2. unpacks it to LivingWorldLauncher\ next to game\ and login\,
//   3. starts LivingWorldLauncher\LivingWorld.exe and closes.
// The folder launcher then removes the root exe and the old script launchers, and offers a desktop
// shortcut. If anything fails the bridge says so and opens as a normal launcher this time.
public static class Bridge
{
    public const string FromBridgeArg = "--from-bridge";

    public static bool ShouldRun(LauncherPaths paths) =>
        Platform.IsWindows && !paths.IsSourceCheckout && LauncherSelfUpdate.SamePath(Environment.ProcessPath, paths.RootExe);

    // Returns true when the folder launcher was started and this process should exit.
    public static async Task<bool> RunAsync(LauncherPaths paths, Action<string> stage, IProgress<double> progress)
    {
        if (!File.Exists(paths.AppExe))
        {
            stage("Getting the new launcher ...");
            var release = await LauncherSelfUpdate.FetchAsync();
            var staged = await new LauncherSelfUpdate(paths).StageAsync(release, progress, stage);
            Downloads.TryDeleteDir(paths.AppDir);
            Directory.Move(staged, paths.AppDir);
        }

        stage("Starting the launcher ...");
        var psi = new ProcessStartInfo
        {
            FileName = paths.AppExe,
            WorkingDirectory = paths.AppDir,
            UseShellExecute = false,
        };
        psi.ArgumentList.Add(FromBridgeArg);
        Process.Start(psi);
        return true;
    }
}
