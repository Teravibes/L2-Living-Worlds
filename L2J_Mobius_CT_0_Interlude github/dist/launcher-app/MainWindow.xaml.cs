using System;
using System.Collections.Generic;
using System.IO;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Win32;
using LivingWorld.Core;

namespace LivingWorld;

public partial class MainWindow : Window
{
    private readonly LauncherPaths _paths;
    private Config _cfg;
    private readonly Updater _updater;
    private readonly LauncherSelfUpdate _launcherUpdate;
    private readonly DispatcherTimer _statusTimer;
    private readonly DiscordPresence _discord;

    private static readonly SolidColorBrush DotOn = new(Color.FromRgb(0x7F, 0xC7, 0x9B));
    private static readonly SolidColorBrush DotOff = new(Color.FromRgb(0x3E, 0x4F, 0x49));
    private static readonly SolidColorBrush DotBusy = new(Color.FromRgb(0xD9, 0xB4, 0x5A));

    private bool _busy;
    private ServerCenterWindow? _serverCenter;
    private UpdateInfo? _pendingUpdate;
    private LauncherRelease? _pendingLauncher;

    // Last port probe results, so UI code can read server state without probing
    // on the dispatcher thread. A closed loopback port takes the full 600 ms
    // connect timeout on Windows, so a synchronous probe freezes the window.
    private bool _loginUp;
    private bool _gameUp;
    private bool _statusRefreshRunning;
    private bool _statusRefreshQueued;

    // Compact view: a small box with the status lights, who is playing, and Play / Stop.
    private const double FullWidth = 1000, FullHeight = 640, MiniWidth = 330, MiniHeight = 236;
    private bool _compact;

    public MainWindow()
    {
        InitializeComponent();

        _paths = LauncherPaths.Discover();
        _cfg = Config.Load(new Ini(_paths.IniPath));
        _updater = new Updater(_paths);
        _launcherUpdate = new LauncherSelfUpdate(_paths);

        LoadIcon();
        VersionText.Text = VersionLine(Coalesce(_updater.InstalledTag(), "unknown"));
        LauncherVersionText.Text = "Launcher " + LauncherSelfUpdate.RunningVersion();

        // Window chrome.
        TitleBar.MouseLeftButtonDown += (_, __) => { try { DragMove(); } catch { } };
        MinButton.Click += (_, __) => WindowState = WindowState.Minimized;
        CloseButton.Click += (_, __) => Close();
        CompactButton.Click += (_, __) => SetCompact(true);
        MiniTitleBar.MouseLeftButtonDown += (_, __) => { try { DragMove(); } catch { } };
        MiniMinButton.Click += (_, __) => WindowState = WindowState.Minimized;
        MiniRestoreButton.Click += (_, __) => SetCompact(false);
        MiniCloseButton.Click += (_, __) => Close();

        // Actions.
        PlayButton.Click += Play_Click;
        StopButton.Click += Stop_Click;
        MiniPlayButton.Click += Play_Click;
        MiniStopButton.Click += Stop_Click;
        SettingsButton.Click += Settings_Click;
        UpdateButton.Click += Update_Click;
        ConfigButton.Click += Config_Click;
        ModulesButton.Click += Modules_Click;
        ServerCenterButton.Click += (_, _) => OpenServerCenter();
        BackupButton.Click += Backup_Click;
        RestoreButton.Click += Restore_Click;
        NewsTabButton.Click += (_, _) => ShowLog(false);
        LogTabButton.Click += (_, _) => ShowLog(true);
        ShowLog(false);

        // Live status lights.
        _statusTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2) };
        _statusTimer.Tick += (_, __) => RefreshStatus();
        _statusTimer.Start();
        RefreshStatus();

        // Discord Rich Presence runs on its own background timer.
        _discord = new DiscordPresence(_paths);
        Closed += (_, __) => _discord.Dispose();

        Loaded += async (_, __) =>
        {
            // Leftovers of a finished launcher update, the old root exe and the old script
            // launchers. Can wait a few seconds for a closing bridge, so off the UI thread.
            if (Updater.IsTestFeed) Log("[test] Updates come from " + Updater.UpdateBase + " (LIVINGWORLD_UPDATE_BASE).");
            await Task.Run(() => LauncherSelfUpdate.CleanupAfterStart(_paths, UiLog));
            OfferDesktopShortcut();
            OpenSetupGuideOnFirstRun();
            await LoadNewsAsync();
            await CheckUpdatesAsync(verbose: false);
        };
    }

    // ---- window icon ------------------------------------------------------

    // The launcher has no background picture any more (the old one was official
    // NCSoft art); only the window icon is loaded from the assets folder.
    private void LoadIcon()
    {
        try
        {
            if (File.Exists(_paths.IconPath))
                Icon = BitmapFrame.Create(new Uri(_paths.IconPath));
        }
        catch { /* the icon is optional */ }
    }

    // ---- What's new / launcher log switch ------------------------------------

    private void ShowLog(bool log)
    {
        NewsPanel.Visibility = log ? Visibility.Collapsed : Visibility.Visible;
        LogPanel.Visibility = log ? Visibility.Visible : Visibility.Collapsed;
        NewsTabButton.Foreground = (Brush)FindResource(log ? "Faint" : "Ink");
        LogTabButton.Foreground = (Brush)FindResource(log ? "Ink" : "Faint");
    }

    // ---- compact view -----------------------------------------------------

    // Switches between the full launcher and the compact box. The window keeps its
    // top-left corner, moved back inside the screen's work area if the larger size
    // would hang off the edge.
    private void SetCompact(bool compact)
    {
        if (compact == _compact) return;
        _compact = compact;
        FullView.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        MiniView.Visibility = compact ? Visibility.Visible : Visibility.Collapsed;
        Width = compact ? MiniWidth : FullWidth;
        Height = compact ? MiniHeight : FullHeight;

        var area = SystemParameters.WorkArea;
        Left = Math.Max(area.Left, Math.Min(Left, area.Right - Width));
        Top = Math.Max(area.Top, Math.Min(Top, area.Bottom - Height));
        UpdatePlayerLine();
    }

    // The compact view's player card: the character's name in gold, with level,
    // class and play time under it. While the launcher is busy it shows the stage.
    private void UpdatePlayerLine()
    {
        if (!_compact) return;
        if (_busy)
        {
            ShowPlayerCard(StageText.Text, null); // starting, stopping or updating: show what is happening
            return;
        }
        var presence = PlayerPresence.Read(_paths);
        if (presence == null)
        {
            ShowPlayerCard(_gameUp ? "Nobody is logged in" : "The server is not running", null);
            return;
        }
        var time = presence.PlayTime;
        ShowPlayerCard(presence.Name, presence.LevelAndClass + (time.Length > 0 ? "  \u00B7  playing " + time : ""));
    }

    private void ShowPlayerCard(string headline, string? detail)
    {
        MiniPlayerName.Text = headline;
        MiniPlayerName.Foreground = (Brush)FindResource(detail != null ? "Gold" : "InkDim");
        MiniPlayerDetail.Text = detail ?? "";
        MiniPlayerDetail.Visibility = detail != null ? Visibility.Visible : Visibility.Collapsed;
    }

    // ---- logging / progress ----------------------------------------------

    private void Log(string line)
    {
        LogBox.AppendText((LogBox.Text.Length == 0 ? "" : Environment.NewLine) + line);
        LogBox.ScrollToEnd();
    }

    private void SetStage(string text, double progress)
    {
        StageText.Text = text;
        Progress.Value = Math.Clamp(progress, 0, 1);
        UpdatePlayerLine();
    }

    private Action<string> UiLog => s => Dispatcher.Invoke(() => Log(s));
    private Action<string, double> UiStage => (t, v) => Dispatcher.Invoke(() => SetStage(t, v));

    // ---- Play / Stop ------------------------------------------------------

    private async void Play_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        SetBusy(true);
        LogBox.Clear();
        _cfg = Config.Load(new Ini(_paths.IniPath));
        var boot = new Boot(_paths, _cfg, UiLog, UiStage);
        OpenServerCenter();
        try
        {
            await Task.Run(boot.Run);
        }
        catch (LauncherException ex)
        {
            Log("[FAIL] " + ex.Message);
            SetStage("Startup failed - see the log.", 0);
        }
        catch (Exception ex)
        {
            Log("[FAIL] " + ex.Message);
            SetStage("Startup failed - see the log.", 0);
        }
        finally
        {
            SetBusy(false);
            RefreshStatus();
        }
    }

    private async void Stop_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        SetBusy(true);
        SetStage("Stopping the server ...", 0);
        _cfg = Config.Load(new Ini(_paths.IniPath));
        var servers = new Servers(_paths, _cfg, UiLog);
        try
        {
            bool ok = await Task.Run(servers.StopAll);
            SetStage(ok ? "Server stopped." : "Shutdown finished with warnings - see the log.", 0);
        }
        catch (Exception ex)
        {
            Log("[FAIL] " + ex.Message);
        }
        finally
        {
            SetBusy(false);
            RefreshStatus();
        }
    }

    private void OpenServerCenter()
    {
        if (_serverCenter == null)
        {
            // No Owner: an owned window minimizes, restores and stays above together with
            // the launcher. The server center and the config editor are full windows of
            // their own with their own taskbar buttons; the app still closes them when the
            // launcher closes (ShutdownMode.OnMainWindowClose in App.xaml.cs).
            _serverCenter = new ServerCenterWindow(_paths);
            _serverCenter.Closed += (_, _) => _serverCenter = null;
            _serverCenter.Show();
        }
        else
        {
            if (_serverCenter.WindowState == WindowState.Minimized) _serverCenter.WindowState = WindowState.Normal;
            _serverCenter.Activate();
        }
    }

    // ---- settings ---------------------------------------------------------

    private async void Settings_Click(object sender, RoutedEventArgs e)
    {
        var dlg = new SettingsWindow(_paths) { Owner = this };
        dlg.ShowDialog();
        _cfg = Config.Load(new Ini(_paths.IniPath));
        if (dlg.WipeRequested)
            await WipeAsync();
    }

    // ---- wipe server ------------------------------------------------------

    // Starts the world over: stops the server, saves a backup to Documents, drops
    // the database and installs a fresh one, and removes the Living Population
    // files that would otherwise carry over. Settings, configs and modules stay.
    private async Task WipeAsync()
    {
        if (_busy) return;
        var confirm = MessageBox.Show(
            "Wipe server deletes everything in this world: every account and character, clans, items, and all bot progress " +
            "(Living Population bots start over too). Your settings, configs and modules are kept.\n\n" +
            "A backup is saved to your Documents folder first, so you can bring it all back with Restore progress.\n\nWipe the server?",
            "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Warning, MessageBoxResult.No);
        if (confirm != MessageBoxResult.Yes) return;
        bool clearMemory = MessageBox.Show(
            "Also clear what the chat bots remember about your characters (the brain memory)?",
            "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.No) == MessageBoxResult.Yes;

        _cfg = Config.Load(new Ini(_paths.IniPath));
        var target = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
            $"LivingWorld-before-wipe-{DateTime.Now:yyyyMMdd-HHmm}.zip");
        var servers = new Servers(_paths, _cfg, UiLog);
        var backup = new Backup(_paths, _cfg, UiLog);
        var db = new Database(_paths, _cfg, UiLog);

        SetBusy(true);
        LogBox.Clear();
        try
        {
            SetStage("Stopping the server ...", 0.05);
            await Task.Run(servers.StopAll);

            SetStage("Backing up before the wipe ...", 0.15);
            bool backedUp = true;
            try
            {
                await Task.Run(() => backup.CreateBackup(target));
            }
            catch (Exception ex)
            {
                Log("[warn] backup failed: " + ex.Message);
                backedUp = false;
                var go = MessageBox.Show(
                    "The backup could not be made:\n\n" + ex.Message +
                    "\n\nThis is expected when the database is already broken. Wipe anyway, without a backup?",
                    "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Warning, MessageBoxResult.No);
                if (go != MessageBoxResult.Yes)
                {
                    SetStage("Wipe cancelled. Nothing was deleted.", 0);
                    return;
                }
            }

            SetStage("Wiping the database ...", 0.5);
            await Task.Run(() =>
            {
                db.EnsureRunning();
                db.DropDatabase();
                UiStage("Installing a fresh database ...", 0.7);
                db.InstallSchemaIfNeeded();
                ServerWipe.RemoveRuntimeFiles(_paths, clearMemory, UiLog);
            });

            SetStage("Server wiped. Press PLAY to start a fresh world.", 1);
            MessageBox.Show(
                "The server was wiped. Press PLAY to start a fresh world." +
                (backedUp ? "\n\nThe old world was backed up to:\n" + target : ""),
                "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (LauncherException ex) { Log("[FAIL] " + ex.Message); SetStage("Wipe failed - see the log.", 0); }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Wipe failed - see the log.", 0); }
        finally { SetBusy(false); RefreshStatus(); }
    }

    // Opens the config editor (l2admin) in its own in-app WebView2 window, no
    // browser. ConfigEditorWindow hosts tools\l2admin\index.html and hands it the
    // server game folder so it opens straight to the config panels. It is modeless,
    // so the server can be up or down while it is used.
    private void Config_Click(object sender, RoutedEventArgs e) => OpenConfigEditor();

    // On a fresh install the config editor opens by itself so the new player meets its first time setup guide
    // before the first Play. A fresh install is one whose world never ran (no game\log\LivingPopulation.json) and
    // whose guide was never finished or skipped (no game\config\setup-wizard-done.txt, which the editor writes).
    // The editor checks the same two files and opens the guide, so an existing player never sees either after an
    // update.
    private void OpenSetupGuideOnFirstRun()
    {
        try
        {
            var marker = Path.Combine(_paths.GameDir, "config", "setup-wizard-done.txt");
            var world = Path.Combine(_paths.GameDir, "log", "LivingPopulation.json");
            if (!Directory.Exists(_paths.GameDir) || File.Exists(marker) || File.Exists(world)) return;
            Log("First start: opening the setup guide in the config editor.");
            OpenConfigEditor();
        }
        catch (Exception ex) { Log("[WARN] setup guide check failed: " + ex.Message); }
    }

    private void OpenConfigEditor()
    {
        var index = _paths.L2AdminIndex;
        var bridge = _paths.L2AdminBridge;
        if (!File.Exists(index) || !File.Exists(bridge))
        {
            MessageBox.Show(
                "The config editor files were not found (tools\\l2admin\\index.html and native-bridge.js). They ship with the pack.",
                "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }
        try
        {
            var gameDir = Directory.Exists(_paths.GameDir) ? _paths.GameDir : null;
            // No Owner, for the same reason as the server center (see OpenServerCenter).
            var win = new ConfigEditorWindow(index, bridge, gameDir, _paths.WebView2UserData);
            win.Show();
            Log("Opening the config editor ...");
        }
        catch (Exception ex)
        {
            Log("[FAIL] could not open the config editor: " + ex.Message);
        }
    }

    // Opens the Installed Modules panel: a modal list of what is in game\modules,
    // with enable, disable, and remove per module. Changes it makes to a module's
    // config\module.ini take effect on the next server start.
    private void Modules_Click(object sender, RoutedEventArgs e)
    {
        var dlg = new ModulesWindow(_paths, _moduleCatalog) { Owner = this };
        dlg.ShowDialog();
        _moduleCatalog ??= dlg.Catalog;
        // A module may have been updated, enabled or removed: count again from disk.
        ShowModuleUpdates();
    }

    // ---- module updates ---------------------------------------------------

    // The live module catalog, fetched once at start. Null when it could not be read
    // (offline): then the Modules button shows no badge and the Modules window tries again.
    private List<CatalogModule>? _moduleCatalog;

    private async Task CheckModuleUpdatesAsync()
    {
        try { _moduleCatalog = await ModuleUpdates.FetchCatalogAsync(); }
        catch (Exception ex)
        {
            _moduleCatalog = null;
            Log("[info] Module updates could not be checked: " + ex.Message);
        }
        ShowModuleUpdates();
    }

    private void ShowModuleUpdates()
    {
        int count = 0;
        if (_moduleCatalog != null)
        {
            try
            {
                var updates = ModuleUpdates.FindUpdates(new Modules(_paths).Scan(), _moduleCatalog);
                count = updates.Count;
                foreach (var u in updates.Values)
                    if (_announcedModuleUpdates.Add(u.Id + "@" + u.Version))
                        Log($"Module update available: {Coalesce(u.Name, u.Id)} {u.Version}. Open Modules to install it.");
            }
            catch (Exception ex) { Log("[info] Could not read the installed modules: " + ex.Message); }
        }
        ModulesBadge.Visibility = count > 0 ? Visibility.Visible : Visibility.Collapsed;
        ModulesBadgeText.Text = count.ToString();
        ModulesButton.ToolTip = count == 0 ? null
            : count == 1 ? "1 module has an update" : count + " modules have an update";
    }

    private readonly HashSet<string> _announcedModuleUpdates = new(StringComparer.OrdinalIgnoreCase);

    // ---- backup / restore -------------------------------------------------

    // Writes a single portable .zip holding a full database dump, the brain memory,
    // the Living Population world state files, the settings and the added modules
    // (Core/Backup.cs), so it restores on a fresh install. Best done with the server
    // stopped for a clean snapshot, so it warns (does not block) if the server is up. The dialog defaults to Documents so
    // the file lives outside the pack folder and survives a reinstall.
    private async void Backup_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        _cfg = Config.Load(new Ini(_paths.IniPath));

        if (_loginUp || _gameUp)
        {
            var go = MessageBox.Show(
                "The server is running. For a clean snapshot it is best to Stop it first, then back up.\n\nBack up anyway?",
                "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Warning);
            if (go != MessageBoxResult.Yes) return;
        }

        var dlg = new SaveFileDialog
        {
            Title = "Save your progress backup",
            FileName = Backup.SuggestedFileName(),
            Filter = "Living World backup (*.zip)|*.zip",
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
        };
        if (dlg.ShowDialog(this) != true) return;
        var target = dlg.FileName;

        SetBusy(true);
        LogBox.Clear();
        SetStage("Backing up your progress ...", 0);
        var backup = new Backup(_paths, _cfg, UiLog);
        try
        {
            await Task.Run(() => backup.CreateBackup(target));
            SetStage("Backup complete.", 1);
            MessageBox.Show(
                "Your progress was backed up to:\n\n" + target +
                "\n\nKeep this file somewhere safe, such as a USB stick or the cloud. To bring it back later, use Restore progress.",
                "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (LauncherException ex) { Log("[FAIL] " + ex.Message); SetStage("Backup failed - see the log.", 0); }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Backup failed - see the log.", 0); }
        finally { SetBusy(false); RefreshStatus(); }
    }

    // Replaces all current progress with a chosen backup. Stops the server first
    // and requires an explicit confirmation because it overwrites the database.
    private async void Restore_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        _cfg = Config.Load(new Ini(_paths.IniPath));

        var dlg = new OpenFileDialog
        {
            Title = "Choose a backup to restore",
            Filter = "Living World backup (*.zip)|*.zip",
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
            CheckFileExists = true,
        };
        if (dlg.ShowDialog(this) != true) return;
        var source = dlg.FileName;

        var confirm = MessageBox.Show(
            "Restoring REPLACES all current progress on this server with the backup:\n\n" + source +
            "\n\nThat is the database, the Living Population world (clock, clans, market, orders, raids), the brain memory, " +
            "your settings and your added modules. The settings files it replaces are saved in the config-backup folder first.\n\n" +
            "The server will be stopped first. This cannot be undone. Continue?",
            "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Warning);
        if (confirm != MessageBoxResult.Yes) return;

        SetBusy(true);
        LogBox.Clear();
        SetStage("Restoring your progress ...", 0);
        var servers = new Servers(_paths, _cfg, UiLog);
        var backup = new Backup(_paths, _cfg, UiLog);
        try
        {
            await Task.Run(() =>
            {
                servers.StopAll();
                backup.RestoreBackup(source);
            });
            SetStage("Restore complete.", 1);
            MessageBox.Show(
                "Your progress was restored. Press PLAY to start the server on the restored data.",
                "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (LauncherException ex) { Log("[FAIL] " + ex.Message); SetStage("Restore failed - see the log.", 0); }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Restore failed - see the log.", 0); }
        finally { SetBusy(false); RefreshStatus(); }
    }

    // ---- updates ----------------------------------------------------------

    private async void Update_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;

        if (_pendingUpdate == null && _pendingLauncher == null)
        {
            UpdateButton.IsEnabled = false;
            await CheckUpdatesAsync(verbose: true);
            UpdateButton.IsEnabled = true;
            if (_pendingUpdate == null && _pendingLauncher == null) return;
        }

        if (_pendingUpdate != null && !await ApplyServerUpdateAsync(_pendingUpdate))
            return;

        if (_pendingLauncher != null)
            await ApplyLauncherUpdateAsync(_pendingLauncher);

        ShowPendingUpdates();
    }

    // Returns false when the player cancelled or the update failed.
    private async Task<bool> ApplyServerUpdateAsync(UpdateInfo info)
    {
        var answer = MessageBox.Show(
            $"Update {info.InstalledTag}  ->  {info.LatestTag}?\n\n" +
            "The patch is downloaded and checked first, then the server is stopped and the patch applied. Your database is not touched. Changed config files are installed at the next server start: your old files are saved in config-backup and the settings you changed are kept.",
            "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Question);
        if (answer != MessageBoxResult.Yes) return false;

        SetBusy(true);
        LogBox.Clear();
        SetStage($"Updating to {info.LatestTag} ...", 0);
        var progress = new System.Progress<double>(v => Progress.Value = v);
        var stopServers = new Action(() => new Servers(_paths, Config.Load(new Ini(_paths.IniPath)), UiLog).StopAll());
        try
        {
            await _updater.ApplyPatchAsync(info.LatestTag, progress, UiLog, stopServers);
            VersionText.Text = VersionLine(info.LatestTag);
            _pendingUpdate = null;
            SetStage("Update complete.", 1);
            return true;
        }
        catch (LauncherException ex) { Log("[FAIL] " + ex.Message); SetStage("Update failed - see the log.", 0); }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Update failed - see the log.", 0); }
        finally
        {
            SetBusy(false);
            RefreshStatus();
        }
        return false;
    }

    // The launcher updates itself from its own release: download and check the new folder,
    // then restart into it. The servers keep running while the launcher restarts.
    private async Task ApplyLauncherUpdateAsync(LauncherRelease release)
    {
        var answer = MessageBox.Show(
            $"A new launcher is available ({LauncherSelfUpdate.RunningVersion()}  ->  {release.Version}).\n\n" +
            "Download it and restart the launcher now? A running server keeps running.",
            "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Question);
        if (answer != MessageBoxResult.Yes) return;

        SetBusy(true);
        SetStage($"Updating the launcher to {release.Version} ...", 0);
        var progress = new System.Progress<double>(v => Progress.Value = v);
        try
        {
            var staged = await _launcherUpdate.StageAsync(release, progress, UiLog);
            SetStage("Restarting the launcher ...", 1);
            LauncherSelfUpdate.StartFinish(staged);
            Application.Current.Shutdown();
        }
        catch (LauncherException ex) { Log("[FAIL] " + ex.Message); SetStage("Launcher update failed - see the log.", 0); SetBusy(false); }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Launcher update failed - see the log.", 0); SetBusy(false); }
    }

    private async Task CheckUpdatesAsync(bool verbose)
    {
        string? error = null;
        try { _pendingUpdate = await _updater.CheckAsync(); }
        catch (Exception ex) { error = ex.Message; }
        try { _pendingLauncher = await _launcherUpdate.CheckAsync(); }
        catch (Exception ex) { if (_launcherUpdate.CanSelfUpdate) error ??= ex.Message; }

        ShowPendingUpdates();
        await CheckModuleUpdatesAsync();
        if (!verbose) return;
        if (error != null)
            MessageBox.Show("Could not check for updates:\n" + error, "Living World Launcher",
                MessageBoxButton.OK, MessageBoxImage.Warning);
        else if (_pendingUpdate == null && _pendingLauncher == null)
            MessageBox.Show("You are up to date.", "Living World Launcher",
                MessageBoxButton.OK, MessageBoxImage.Information);
    }

    private void ShowPendingUpdates()
    {
        var parts = new List<string>();
        if (_pendingUpdate != null) parts.Add("Update available: " + _pendingUpdate.LatestTag);
        if (_pendingLauncher != null) parts.Add("New launcher: " + _pendingLauncher.Version);
        UpdateText.Text = string.Join("   ", parts);
        UpdateButtonText.Text = parts.Count > 0 ? "Update now" : "Check for updates";
    }

    private static string VersionLine(string serverTag) => serverTag;

    // Once per install: the launcher lives in LivingWorldLauncher\, so offer a desktop shortcut.
    private void OfferDesktopShortcut()
    {
        if (_paths.IsSourceCheckout || !LauncherSelfUpdate.SamePath(Environment.ProcessPath, _paths.AppExe)) return;
        if (File.Exists(_paths.ShortcutOfferedMarker)) return;
        try { File.WriteAllText(_paths.ShortcutOfferedMarker, DateTime.Now.ToString("s")); } catch { return; }

        var lnk = Shortcut.DesktopPath();
        if (File.Exists(lnk)) return;
        var answer = MessageBox.Show(
            "The launcher now lives in the LivingWorldLauncher folder of your server.\n\nPut a \"Living World\" shortcut on your desktop?",
            "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Question);
        if (answer != MessageBoxResult.Yes) return;
        try
        {
            Shortcut.Create(lnk, _paths.AppExe, _paths.AppDir, "Living World Launcher");
            Log("Desktop shortcut created.");
        }
        catch (Exception ex) { Log("[warn] Could not create the desktop shortcut: " + ex.Message); }
    }

    // ---- news -------------------------------------------------------------

    private async Task LoadNewsAsync()
    {
        try
        {
            var items = await _updater.FetchNewsAsync();
            if (items.Count == 0)
            {
                ShowNewsMessage("No news yet. Check back after the next release.");
                return;
            }
            var views = new List<object>();
            foreach (var n in items)
                views.Add(new
                {
                    n.Title,
                    Body = string.IsNullOrWhiteSpace(n.Body) ? "(no notes)" : n.Body,
                    DateText = n.Date?.ToLocalTime().ToString("d MMM yyyy") ?? ""
                });
            NewsList.ItemsSource = views;
            NewsEmpty.Visibility = Visibility.Collapsed;
        }
        catch (Exception ex)
        {
            ShowNewsMessage("News is offline right now (" + ex.Message + "). You can still play.");
        }
    }

    private void ShowNewsMessage(string text)
    {
        NewsList.ItemsSource = null;
        NewsEmpty.Text = text;
        NewsEmpty.Visibility = Visibility.Visible;
    }

    // ---- status -----------------------------------------------------------

    // Checks the four ports in parallel on the thread pool and applies the result
    // on the UI thread. Only one refresh runs at a time; a request that arrives
    // while one is running (for example right after Play or Stop finishes) is
    // queued so the lights reflect the newest state instead of a stale probe.
    private async void RefreshStatus()
    {
        if (_statusRefreshRunning)
        {
            _statusRefreshQueued = true;
            return;
        }

        _statusRefreshRunning = true;
        try
        {
            do
            {
                _statusRefreshQueued = false;

                var dbTask = Task.Run(() => Ports.IsListening(Ports.Database));
                var loginTask = Task.Run(() => Ports.IsListening(Ports.Login));
                var gameTask = Task.Run(() => Ports.IsListening(Ports.Game));
                var brainTask = Task.Run(() => Ports.IsListening(Ports.Brain));
                var metricsTask = Task.Run(() => ServerMetrics.Read(_paths.GameDir));
                var targetTask = Task.Run(ReadPopulationTarget);
                await Task.WhenAll(dbTask, loginTask, gameTask, brainTask, metricsTask, targetTask);

                bool db = dbTask.Result;
                bool login = loginTask.Result;
                bool game = gameTask.Result;
                bool brain = brainTask.Result;
                _loginUp = login;
                _gameUp = game;

                SetDot(DbDot, DbState, db);
                SetDot(LoginDot, LoginState, login);
                SetDot(GameDot, GameState, game);
                SetDot(BrainDot, BrainState, brain);
                MiniDbDot.Fill = DbDot.Fill;
                MiniLoginDot.Fill = LoginDot.Fill;
                MiniGameDot.Fill = GameDot.Fill;
                MiniBrainDot.Fill = BrainDot.Fill;
                UpdatePlayerLine();
                ShowWorldNumbers(metricsTask.Result, targetTask.Result);

                bool anyServer = login || game || brain;
                ShowStatusPill(game, anyServer);
                if (!_busy)
                {
                    PlayButton.IsEnabled = !anyServer;
                    StopButton.IsEnabled = anyServer || File.Exists(_paths.RegistryPath);
                    MiniPlayButton.IsEnabled = PlayButton.IsEnabled;
                    MiniStopButton.IsEnabled = StopButton.IsEnabled;
                    if (anyServer && StageText.Text == "Ready to launch.")
                        StageText.Text = "Server is running.";
                }
            }
            while (_statusRefreshQueued);
        }
        finally
        {
            _statusRefreshRunning = false;
        }
    }

    // The title bar pill: green when the game server answers, gold while the
    // launcher is starting, stopping or updating, grey when nothing runs.
    private void ShowStatusPill(bool game, bool anyServer)
    {
        string text;
        SolidColorBrush color;
        if (_busy) { text = "Working"; color = DotBusy; }
        else if (game) { text = "Server running"; color = DotOn; }
        else if (anyServer) { text = "Server starting"; color = DotBusy; }
        else { text = "Server offline"; color = DotOff; }
        StatusPillText.Text = text;
        StatusPillText.Foreground = color == DotOff ? (Brush)FindResource("InkDim") : color;
        StatusPillDot.Fill = color;
        StatusPillGlow.Color = color.Color;
        StatusPillGlow.Opacity = color == DotOff ? 0 : 0.9;
    }

    // Uptime, players and living bots from the game server's server-center.json
    // (the same numbers Server center shows). Dashes while the server is down.
    private void ShowWorldNumbers(ServerMetrics? metrics, int target)
    {
        if (metrics == null)
        {
            UptimeText.Text = "-";
            PlayersText.Text = "-";
            BotsText.Text = target > 0 ? "0 / " + target : "-";
            BotsBar.Value = 0;
            return;
        }
        var up = TimeSpan.FromMilliseconds(metrics.UptimeMs);
        UptimeText.Text = up.TotalDays >= 1 ? $"{(int)up.TotalDays} d {up.Hours} h"
            : up.TotalHours >= 1 ? $"{(int)up.TotalHours} h {up.Minutes} min" : $"{up.Minutes} min";
        PlayersText.Text = metrics.Players is int p ? p + " online" : "-";
        int bots = metrics.LivingBots ?? 0;
        BotsText.Text = metrics.LivingBots == null ? "-" : target > 0 ? bots + " / " + target : bots.ToString();
        BotsBar.Value = target > 0 ? Math.Min(1.0, bots / (double)target) : 0;
    }

    // PopulationSize from the Living Population module, or 0 when the module or
    // the key is missing. The file has no sections, so it is read line by line.
    private int ReadPopulationTarget()
    {
        try
        {
            var path = Path.Combine(_paths.ModulesDir, "living-population", "config", "module.ini");
            if (!File.Exists(path)) return 0;
            using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            using var reader = new StreamReader(file);
            string? line;
            while ((line = reader.ReadLine()) != null)
            {
                int eq = line.IndexOf('=');
                if (eq < 0 || line.TrimStart().StartsWith('#')) continue;
                if (!line[..eq].Trim().Equals("PopulationSize", StringComparison.OrdinalIgnoreCase)) continue;
                return int.TryParse(line[(eq + 1)..].Trim(), out int n) && n > 0 ? n : 0;
            }
        }
        catch (IOException) { }
        catch (UnauthorizedAccessException) { }
        return 0;
    }

    private static void SetDot(System.Windows.Shapes.Ellipse dot, System.Windows.Controls.TextBlock label, bool on)
    {
        dot.Fill = on ? DotOn : DotOff;
        label.Text = on ? "online" : "offline";
    }

    private void SetBusy(bool busy)
    {
        _busy = busy;
        if (busy) ShowLog(true);
        ShowStatusPill(_gameUp, _loginUp || _gameUp);
        PlayButton.IsEnabled = !busy;
        StopButton.IsEnabled = !busy && (_loginUp || _gameUp || File.Exists(_paths.RegistryPath));
        MiniPlayButton.IsEnabled = PlayButton.IsEnabled;
        MiniStopButton.IsEnabled = StopButton.IsEnabled;
        SettingsButton.IsEnabled = !busy;
        UpdateButton.IsEnabled = !busy;
        BackupButton.IsEnabled = !busy;
        RestoreButton.IsEnabled = !busy;
    }

    private static string Coalesce(string v, string fallback) =>
        string.IsNullOrWhiteSpace(v) ? fallback : v;
}
