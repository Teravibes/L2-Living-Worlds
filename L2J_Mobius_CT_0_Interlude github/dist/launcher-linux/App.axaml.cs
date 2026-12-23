using System;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Markup.Xaml;
using Avalonia.Threading;

namespace LivingWorld;

public partial class App : Application
{
    // Set by Program when a launcher update could not be finished: shown in place of the launcher.
    public static string? StartupError;

    public override void Initialize() => AvaloniaXamlLoader.Load(this);

    public override void OnFrameworkInitializationCompleted()
    {
        // A launcher must never die with a raw crash. Turn an unhandled UI-thread exception
        // into a readable message and keep going where we can.
        Dispatcher.UIThread.UnhandledException += (_, e) =>
        {
            e.Handled = true;
            var owner = (ApplicationLifetime as IClassicDesktopStyleApplicationLifetime)?.MainWindow;
            _ = Dialogs.Show(owner, e.Exception.Message, DialogIcon.Warning);
        };

        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            if (StartupError != null)
            {
                var box = Dialogs.Create(StartupError, DialogIcon.Warning, DialogButtons.Ok);
                desktop.MainWindow = box;
            }
            else
            {
                desktop.MainWindow = new MainWindow();
                desktop.ShutdownMode = ShutdownMode.OnMainWindowClose;
            }
        }
        base.OnFrameworkInitializationCompleted();
    }
}
