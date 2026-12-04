using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;
using LivingWorld.Core;

namespace LivingWorld;

public partial class App : Application
{
    public App()
    {
        // A launcher must never die with a raw WPF crash dialog. Turn any
        // unhandled UI-thread exception into a readable message and keep going
        // where we can, so a failed news fetch or a bad path never kills boot.
        DispatcherUnhandledException += OnDispatcherUnhandledException;
    }

    protected override async void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);

        // Second half of a launcher update: this is the new launcher, started from its staged
        // folder. Swap it in and start it, then exit.
        if (Array.IndexOf(e.Args, LauncherSelfUpdate.FinishArg) >= 0)
        {
            var error = LauncherSelfUpdate.FinishUpdate(e.Args);
            if (error != null)
                MessageBox.Show(error, "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Warning);
            Shutdown();
            return;
        }

        // An older install: move it to the folder launcher first.
        var paths = LauncherPaths.Discover();
        if (Bridge.ShouldRun(paths))
        {
            var (window, text, bar) = BridgeWindow();
            window.Show();
            try
            {
                var progress = new Progress<double>(v => bar.Value = v);
                if (await Bridge.RunAsync(paths, s => text.Text = s, progress))
                {
                    Shutdown();
                    return;
                }
            }
            catch (Exception ex)
            {
                MessageBox.Show(
                    "The launcher could not move to its new folder:\n\n" + ex.Message +
                    "\n\nIt opens from here this time and tries again at the next start.",
                    "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Warning);
            }
            finally
            {
                window.Close();
            }
        }

        var main = new MainWindow();
        MainWindow = main;
        ShutdownMode = ShutdownMode.OnMainWindowClose;
        main.Show();
    }

    // A small progress box for the one-time move to the folder launcher.
    private static (Window, TextBlock, ProgressBar) BridgeWindow()
    {
        var text = new TextBlock { Text = "Updating the launcher ...", Margin = new Thickness(0, 0, 0, 12), TextWrapping = TextWrapping.Wrap };
        var bar = new ProgressBar { Minimum = 0, Maximum = 1, Height = 14 };
        var panel = new StackPanel { Margin = new Thickness(20) };
        panel.Children.Add(new TextBlock
        {
            Text = "The launcher is moving to its own folder (LivingWorldLauncher). This happens once.",
            FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 8), TextWrapping = TextWrapping.Wrap,
        });
        panel.Children.Add(text);
        panel.Children.Add(bar);
        var window = new Window
        {
            Title = "Living World Launcher",
            Width = 440, SizeToContent = SizeToContent.Height,
            WindowStartupLocation = WindowStartupLocation.CenterScreen,
            ResizeMode = ResizeMode.NoResize,
            Background = Brushes.White,
            Content = panel,
        };
        return (window, text, bar);
    }

    private void OnDispatcherUnhandledException(object sender, DispatcherUnhandledExceptionEventArgs e)
    {
        MessageBox.Show(
            e.Exception.Message,
            "Living World Launcher",
            MessageBoxButton.OK,
            MessageBoxImage.Warning);
        e.Handled = true;
    }
}
