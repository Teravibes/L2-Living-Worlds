using System;
using System.IO;
using System.Linq;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Platform.Storage;
using LivingWorld.Core;

namespace LivingWorld;

// Edits launcher.ini in place (comments preserved) so the player never has to open the file by
// hand. Only the keys shown here are written; everything else in the file is left untouched.
// The same window as on Windows, plus the client's Run with command (Wine) for Linux.
public partial class SettingsWindow : Window
{
    private readonly LauncherPaths _paths;
    private readonly Ini _ini;

    // Set when the player pressed Wipe server. The main window runs the wipe after this dialog
    // closes, so it can show progress and the log.
    public bool WipeRequested { get; private set; }

    public SettingsWindow() : this(LauncherPaths.Discover()) { }

    public SettingsWindow(LauncherPaths paths)
    {
        InitializeComponent();
        _paths = paths;
        _ini = new Ini(paths.IniPath);

        TitleBar.PointerPressed += (_, e) => { if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) BeginMoveDrag(e); };
        JavaBrowse.Click += JavaBrowse_Click;
        ClientBrowse.Click += ClientBrowse_Click;
        BrainSetupButton.Click += BrainSetup_Click;
        SaveButton.Click += Save_Click;
        CancelButton.Click += (_, _) => Close();
        WipeButton.Click += (_, _) => { WipeRequested = true; Close(); };
        KeyDown += (_, e) => { if (e.Key == Key.Escape) Close(); };

        var cfg = Config.Load(_ini);
        JavaHomeBox.Text = cfg.JavaHome;
        HostBox.Text = cfg.DbHost;
        PortBox.Text = cfg.DbPort;
        UserBox.Text = cfg.DbUser;
        PasswordBox.Text = cfg.DbPassword;
        DatabaseBox.Text = cfg.Database;
        MysqlBinBox.Text = cfg.MysqlBin;
        DataDirBox.Text = cfg.DataDir;
        AutoStartMysqlCheck.IsChecked = cfg.AutoStartMysql;
        StartLoginCheck.IsChecked = cfg.StartLogin;
        StartGameCheck.IsChecked = cfg.StartGame;
        StartBrainCheck.IsChecked = cfg.StartBrain;
        ClientExeBox.Text = cfg.ClientExe;
        RunWithBox.Text = cfg.ClientRunWith;
        LaunchClientCheck.IsChecked = cfg.LaunchClient;
    }

    private async void JavaBrowse_Click(object? sender, RoutedEventArgs e)
    {
        var files = await StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = "Select java (inside the JDK's bin folder)",
            AllowMultiple = false,
        });
        var file = files.FirstOrDefault()?.TryGetLocalPath();
        if (file == null) return;
        // JavaHome is the folder that CONTAINS bin/java.
        var bin = Path.GetDirectoryName(file);
        var home = bin != null ? Path.GetDirectoryName(bin) : null;
        JavaHomeBox.Text = home ?? "";
    }

    private async void ClientBrowse_Click(object? sender, RoutedEventArgs e)
    {
        var files = await StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = "Select the L2 client exe",
            AllowMultiple = false,
            FileTypeFilter = new[]
            {
                new FilePickerFileType("Windows programs") { Patterns = new[] { "*.exe", "*.EXE" } },
                FilePickerFileTypes.All,
            },
        });
        var file = files.FirstOrDefault()?.TryGetLocalPath();
        if (file != null) ClientExeBox.Text = file;
    }

    // Opens the interactive brain setup (setup_brain.sh) in a terminal window so the player can
    // install Ollama and the Python environment and pick a model. A terminal is needed because the
    // script asks questions and shows its progress.
    private async void BrainSetup_Click(object? sender, RoutedEventArgs e)
    {
        var brain = _paths.FindBrainSetup();
        if (brain == null)
        {
            await Dialogs.Warn(this,
                "Brain setup was not found (brain/setup_brain.sh). It ships with the pack; a source checkout keeps setup_brain.sh beside the dist folder.");
            return;
        }
        var dir = Path.GetDirectoryName(brain) ?? _paths.DistDir;
        // Keep the terminal open after the script ends, so its last messages can be read.
        var script = "bash \"$0\"; echo; read -r -p 'Press Enter to close this window. ' _";
        if (!Platform.StartInTerminal("/bin/bash", new[] { "-c", script, brain }, dir))
        {
            await Dialogs.Warn(this,
                "No terminal program was found to run the brain setup in.\n\nOpen a terminal yourself and run:\n\nbash \"" + brain + "\"");
        }
    }

    private void Save_Click(object? sender, RoutedEventArgs e)
    {
        _ini.Set("java", "JavaHome", (JavaHomeBox.Text ?? "").Trim());

        _ini.Set("database", "Host", (HostBox.Text ?? "").Trim());
        _ini.Set("database", "Port", (PortBox.Text ?? "").Trim());
        _ini.Set("database", "User", (UserBox.Text ?? "").Trim());
        _ini.Set("database", "Password", PasswordBox.Text ?? "");
        _ini.Set("database", "Database", (DatabaseBox.Text ?? "").Trim());
        _ini.Set("database", "MysqlBin", (MysqlBinBox.Text ?? "").Trim());
        _ini.Set("database", "DataDir", (DataDirBox.Text ?? "").Trim());
        _ini.Set("database", "AutoStartMysql", Bool(AutoStartMysqlCheck.IsChecked));

        _ini.Set("servers", "StartLogin", Bool(StartLoginCheck.IsChecked));
        _ini.Set("servers", "StartGame", Bool(StartGameCheck.IsChecked));
        _ini.Set("servers", "StartBrain", Bool(StartBrainCheck.IsChecked));

        _ini.Set("client", "ClientExe", (ClientExeBox.Text ?? "").Trim());
        _ini.Set("client", "RunWith", (RunWithBox.Text ?? "").Trim());
        _ini.Set("client", "LaunchClient", Bool(LaunchClientCheck.IsChecked));

        _ini.Save();
        Close();
    }

    private static string Bool(bool? v) => v == true ? "true" : "false";
}
