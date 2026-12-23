using System;
using Avalonia;
using LivingWorld.Core;

namespace LivingWorld;

internal static class Program
{
    [STAThread]
    public static int Main(string[] args)
    {
        // Second half of a launcher update: this is the new launcher, started from its staged
        // folder. Swap it in and start it, then exit, before any window opens.
        if (Array.IndexOf(args, LauncherSelfUpdate.FinishArg) >= 0)
        {
            var error = LauncherSelfUpdate.FinishUpdate(args);
            if (error != null)
            {
                Console.Error.WriteLine(error);
                App.StartupError = error;
                return BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
            }
            return 0;
        }

        return BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
    }

    public static AppBuilder BuildAvaloniaApp() =>
        AppBuilder.Configure<App>()
            .UsePlatformDetect()
            .WithInterFont()
            .With(new X11PlatformOptions { WmClass = "LivingWorld" })
            .LogToTrace();
}
