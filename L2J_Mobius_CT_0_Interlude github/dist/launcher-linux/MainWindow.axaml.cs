using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Ellipse = Avalonia.Controls.Shapes.Ellipse;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Platform;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using LivingWorld.Core;

namespace LivingWorld;

// The Linux launcher window: the same window as launcher-app/MainWindow (WPF), with the same
// panels, buttons and texts, on top of the same Core classes. Where the Windows launcher shows
// a modal MessageBox this one awaits Dialogs.Show, and the config editor opens in the player's
// browser (ConfigEditorServer) because Linux has no WebView2.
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
    private ConfigEditorServer? _configEditor;
    private UpdateInfo? _pendingUpdate;
    private LauncherRelease? _pendingLauncher;

    // Last port probe results, so UI code can read server state without probing on the UI thread.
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
        VersionText.Text = Coalesce(_updater.InstalledTag(), "unknown");
        LauncherVersionText.Text = "Launcher " + LauncherSelfUpdate.RunningVersion();

        // Window chrome.
        TitleBar.PointerPressed += DragWindow;
        MiniTitleBar.PointerPressed += DragWindow;
        MinButton.Click += (_, _) => WindowState = WindowState.Minimized;
        CloseButton.Click += (_, _) => Close();
        CompactButton.Click += (_, _) => SetCompact(true);
        MiniMinButton.Click += (_, _) => WindowState = WindowState.Minimized;
        MiniRestoreButton.Click += (_, _) => SetCompact(false);
        MiniCloseButton.Click += (_, _) => Close();

        // Actions.
        PlayButton.Click += Play_Click;
        StopButton.Click += Stop_Click;
        MiniPlayButton.Click += Play_Click;
        MiniStopButton.Click += Stop_Click;
        SettingsButton.Click += Settings_Click;
        UpdateButton.Click += Update_Click;
        ConfigButton.Click += (_, _) => OpenConfigEditor();
        ModulesButton.Click += Modules_Click;
        ServerCenterButton.Click += (_, _) => OpenServerCenter();
        BackupButton.Click += Backup_Click;
        RestoreButton.Click += Restore_Click;
        NewsTabButton.Click += (_, _) => ShowLog(false);
        LogTabButton.Click += (_, _) => ShowLog(true);
        ShowLog(false);

        // Live status lights.
        _statusTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2) };
        _statusTimer.Tick += (_, _) => RefreshStatus();
        _statusTimer.Start();
        RefreshStatus();

        // Discord Rich Presence runs on its own background timer.
        _discord = new DiscordPresence(_paths);
        Closed += (_, _) =>
        {
            _statusTimer.Stop();
            _discord.Dispose();
            _configEditor?.Dispose();
            _serverCenter?.Close();
        };

        Opened += async (_, _) =>
        {
            if (Updater.IsTestFeed) Log("[test] Updates come from " + Updater.UpdateBase + " (LIVINGWORLD_UPDATE_BASE).");
            await Task.Run(() => LauncherSelfUpdate.CleanupAfterStart(_paths, UiLog));
            await OfferDesktopShortcut();
            OpenSetupGuideOnFirstRun();
            await LoadNewsAsync();
            await CheckUpdatesAsync(verbose: false);
        };
    }

    private void DragWindow(object? sender, PointerPressedEventArgs e)
    {
        if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed && e.Source is not Button)
            BeginMoveDrag(e);
    }

    // ---- window icon ------------------------------------------------------

    private void LoadIcon()
    {
        try
        {
            if (File.Exists(_paths.IconPngPath))
                Icon = new WindowIcon(_paths.IconPngPath);
            else
                Icon = new WindowIcon(AssetLoader.Open(new Uri("avares://LivingWorld/Assets/launcher.png")));
        }
        catch { /* the icon is optional */ }
    }

    // ---- What's new / launcher log switch ------------------------------------

    private void ShowLog(bool log)
    {
        NewsPanel.IsVisible = !log;
        LogPanel.IsVisible = log;
        NewsTabButton.Classes.Set("active", !log);
        LogTabButton.Classes.Set("active", log);
    }

    // ---- compact view -----------------------------------------------------

    // Switches between the full launcher and the compact box. The window keeps its top-left
    // corner, moved back inside the screen's work area if the larger size would hang off.
    private void SetCompact(bool compact)
    {
        if (compact == _compact) return;
        _compact = compact;
        FullView.IsVisible = !compact;
        MiniView.IsVisible = compact;
        Width = compact ? MiniWidth : FullWidth;
        Height = compact ? MiniHeight : FullHeight;

        var screen = Screens.ScreenFromWindow(this) ?? Screens.Primary;
        if (screen != null)
        {
            var area = screen.WorkingArea;
            double scale = screen.Scaling;
            int w = (int)(Width * scale), h = (int)(Height * scale);
            int x = Math.Max(area.X, Math.Min(Position.X, area.Right - w));
            int y = Math.Max(area.Y, Math.Min(Position.Y, area.Bottom - h));
            Position = new PixelPoint(x, y);
        }
        UpdatePlayerLine();
    }

    // The compact view's player card: the character's name in gold, with level, class and play
    // time under it. While the launcher is busy it shows the stage.
    private void UpdatePlayerLine()
    {
        if (!_compact) return;
        if (_busy)
        {
            ShowPlayerCard(StageText.Text ?? "", null);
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
        MiniPlayerName.Foreground = Dialogs.Res(detail != null ? "Gold" : "InkDim");
        MiniPlayerDetail.Text = detail ?? "";
        MiniPlayerDetail.IsVisible = detail != null;
    }

    // ---- logging / progress ----------------------------------------------

    private void Log(string line)
    {
        LogBox.Text = (string.IsNullOrEmpty(LogBox.Text) ? "" : LogBox.Text + Environment.NewLine) + line;
        LogBox.CaretIndex = LogBox.Text.Length;
    }

    private void ClearLog() => LogBox.Text = "";

    private void SetStage(string text, double progress)
    {
        StageText.Text = text;
        Progress.Value = Math.Clamp(progress, 0, 1);
        UpdatePlayerLine();
    }

    private Action<string> UiLog => s => Dispatcher.UIThread.Invoke(() => Log(s));
    private Action<string, double> UiStage => (t, v) => Dispatcher.UIThread.Invoke(() => SetStage(t, v));

    // ---- Play / Stop ------------------------------------------------------

    private async void Play_Click(object? sender, RoutedEventArgs e)
    {
        if (_busy) return;
        SetBusy(true);
        ClearLog();
        _cfg = Config.Load(new Ini(_paths.IniPath));
        var boot = new Boot(_paths, _cfg, UiLog, UiStage);
        OpenServerCenter();
        try
        {
            await Task.Run(boot.Run);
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

    private async void Stop_Click(object? sender, RoutedEventArgs e)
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
            // Not owned: the server center is a full window of its own with its own taskbar
            // entry. The launcher closes it when it closes.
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

    private async void Settings_Click(object? sender, RoutedEventArgs e)
    {
        var dlg = new SettingsWindow(_paths);
        await dlg.ShowDialog(this);
        _cfg = Config.Load(new Ini(_paths.IniPath));
        if (dlg.WipeRequested)
            await WipeAsync();
    }

    // ---- wipe server ------------------------------------------------------

    // Starts the world over: stops the server, saves a backup to Documents, drops the database and
    // installs a fresh one, and removes the Living Population files that would otherwise carry
    // over. Settings, configs and modules stay.
    private async Task WipeAsync()
    {
        if (_busy) return;
        if (!await Dialogs.Ask(this,
                "Wipe server deletes everything in this world: every account and character, clans, items, and all bot progress " +
                "(Living Population bots start over too). Your settings, configs and modules are kept.\n\n" +
                "A backup is saved to your Documents folder first, so you can bring it all back with Restore progress.\n\nWipe the server?",
                DialogIcon.Warning))
            return;
        bool clearMemory = await Dialogs.Ask(this,
            "Also clear what the chat bots remember about your characters (the brain memory)?");

        _cfg = Config.Load(new Ini(_paths.IniPath));
        var target = Path.Combine(DocumentsFolder(), $"LivingWorld-before-wipe-{DateTime.Now:yyyyMMdd-HHmm}.zip");
        var servers = new Servers(_paths, _cfg, UiLog);
        var backup = new Backup(_paths, _cfg, UiLog);
        var db = new Database(_paths, _cfg, UiLog);

        SetBusy(true);
        ClearLog();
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
                if (!await Dialogs.Ask(this,
                        "The backup could not be made:\n\n" + ex.Message +
                        "\n\nThis is expected when the database is already broken. Wipe anyway, without a backup?",
                        DialogIcon.Warning))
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
            await Dialogs.Info(this,
                "The server was wiped. Press PLAY to start a fresh world." +
                (backedUp ? "\n\nThe old world was backed up to:\n" + target : ""));
        }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Wipe failed - see the log.", 0); }
        finally { SetBusy(false); RefreshStatus(); }
    }

    // ---- config editor ----------------------------------------------------

    // On a fresh install the config editor opens by itself so the new player meets its first time
    // setup guide before the first Play. A fresh install is one whose world never ran (no
    // game/log/LivingPopulation.json) and whose guide was never finished or skipped (no
    // game/config/setup-wizard-done.txt, which the editor writes).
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

    // Linux has no WebView2, so the config editor (tools/l2admin) opens in the player's own
    // browser. A small file bridge inside this launcher, reachable only from this computer and
    // only with a secret address, lets the page read and write the server's files exactly as the
    // Windows window does (ConfigEditorServer).
    // xdg-open first; if it is missing, ask the desktop through Avalonia's launcher.
    private async Task<bool> OpenInBrowser(string url)
    {
        try { Platform.Open(url); return true; }
        catch
        {
            try { return await Launcher.LaunchUriAsync(new Uri(url)); }
            catch { return false; }
        }
    }

    private async void OpenConfigEditor()
    {
        var index = _paths.L2AdminIndex;
        var bridge = _paths.L2AdminBridge;
        if (!File.Exists(index) || !File.Exists(bridge))
        {
            await Dialogs.Warn(this,
                "The config editor files were not found (tools/l2admin/index.html and native-bridge.js). They ship with the pack.");
            return;
        }
        try
        {
            _configEditor ??= new ConfigEditorServer(_paths, this);
            var url = _configEditor.Start();
            Log("Opening the config editor in your browser ...");
            Log("If no browser opens, paste this address into one: " + url);
            if (!await OpenInBrowser(url))
                Log("[warn] no browser could be started (xdg-open is missing). Paste the address above into your browser.");
        }
        catch (Exception ex)
        {
            Log("[FAIL] could not open the config editor: " + ex.Message);
        }
    }

    // ---- modules ----------------------------------------------------------

    private async void Modules_Click(object? sender, RoutedEventArgs e)
    {
        var dlg = new ModulesWindow(_paths, _moduleCatalog);
        await dlg.ShowDialog(this);
        _moduleCatalog ??= dlg.Catalog;
        ShowModuleUpdates();
    }

    // The live module catalog, fetched once at start. Null when it could not be read (offline).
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
        ModulesBadge.IsVisible = count > 0;
        ModulesBadgeText.Text = count.ToString();
        ToolTip.SetTip(ModulesButton, count == 0 ? null
            : count == 1 ? "1 module has an update" : count + " modules have an update");
    }

    private readonly HashSet<string> _announcedModuleUpdates = new(StringComparer.OrdinalIgnoreCase);

    // ---- backup / restore -------------------------------------------------

    private static string DocumentsFolder()
    {
        var docs = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
        return Directory.Exists(docs) ? docs : Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
    }

    private static readonly FilePickerFileType BackupType = new("Living World backup") { Patterns = new[] { "*.zip" } };

    // Writes a single portable .zip holding a full database dump, the brain memory, the Living
    // Population world state files, the settings and the added modules (Core/Backup.cs).
    private async void Backup_Click(object? sender, RoutedEventArgs e)
    {
        if (_busy) return;
        _cfg = Config.Load(new Ini(_paths.IniPath));

        if (_loginUp || _gameUp)
        {
            if (!await Dialogs.Ask(this,
                    "The server is running. For a clean snapshot it is best to Stop it first, then back up.\n\nBack up anyway?",
                    DialogIcon.Warning))
                return;
        }

        var file = await StorageProvider.SaveFilePickerAsync(new FilePickerSaveOptions
        {
            Title = "Save your progress backup",
            SuggestedFileName = Backup.SuggestedFileName(),
            DefaultExtension = "zip",
            FileTypeChoices = new[] { BackupType },
            SuggestedStartLocation = await StorageProvider.TryGetFolderFromPathAsync(DocumentsFolder()),
        });
        var target = file?.TryGetLocalPath();
        if (target == null) return;

        SetBusy(true);
        ClearLog();
        SetStage("Backing up your progress ...", 0);
        var backup = new Backup(_paths, _cfg, UiLog);
        try
        {
            await Task.Run(() => backup.CreateBackup(target));
            SetStage("Backup complete.", 1);
            await Dialogs.Info(this,
                "Your progress was backed up to:\n\n" + target +
                "\n\nKeep this file somewhere safe, such as a USB stick or the cloud. To bring it back later, use Restore progress.");
        }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Backup failed - see the log.", 0); }
        finally { SetBusy(false); RefreshStatus(); }
    }

    // Replaces all current progress with a chosen backup. Stops the server first.
    private async void Restore_Click(object? sender, RoutedEventArgs e)
    {
        if (_busy) return;
        _cfg = Config.Load(new Ini(_paths.IniPath));

        var files = await StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = "Choose a backup to restore",
            AllowMultiple = false,
            FileTypeFilter = new[] { BackupType },
            SuggestedStartLocation = await StorageProvider.TryGetFolderFromPathAsync(DocumentsFolder()),
        });
        var source = files.FirstOrDefault()?.TryGetLocalPath();
        if (source == null) return;

        if (!await Dialogs.Ask(this,
                "Restoring REPLACES all current progress on this server with the backup:\n\n" + source +
                "\n\nThat is the database, the Living Population world (clock, clans, market, orders, raids), the brain memory, " +
            "your settings and your added modules. The settings files it replaces are saved in the config-backup folder first.\n\n" +
            "The server will be stopped first. This cannot be undone. Continue?",
                DialogIcon.Warning))
            return;

        SetBusy(true);
        ClearLog();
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
            await Dialogs.Info(this, "Your progress was restored. Press PLAY to start the server on the restored data.");
        }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Restore failed - see the log.", 0); }
        finally { SetBusy(false); RefreshStatus(); }
    }

    // ---- updates ----------------------------------------------------------

    private async void Update_Click(object? sender, RoutedEventArgs e)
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
        if (!await Dialogs.Ask(this,
                $"Update {info.InstalledTag}  ->  {info.LatestTag}?\n\n" +
                "The patch is downloaded and checked first, then the server is stopped and the patch applied. Your database is not touched. Changed config files are installed at the next server start: your old files are saved in config-backup and the settings you changed are kept.",
                DialogIcon.Question, DialogResult.Yes))
            return false;

        SetBusy(true);
        ClearLog();
        SetStage($"Updating to {info.LatestTag} ...", 0);
        var progress = new Progress<double>(v => Progress.Value = v);
        var stopServers = new Action(() => new Servers(_paths, Config.Load(new Ini(_paths.IniPath)), UiLog).StopAll());
        try
        {
            await _updater.ApplyPatchAsync(info.LatestTag, progress, UiLog, stopServers);
            VersionText.Text = info.LatestTag;
            _pendingUpdate = null;
            SetStage("Update complete.", 1);
            return true;
        }
        catch (Exception ex) { Log("[FAIL] " + ex.Message); SetStage("Update failed - see the log.", 0); }
        finally
        {
            SetBusy(false);
            RefreshStatus();
        }
        return false;
    }

    // The launcher updates itself from its own release (launcher-linux.json): download and check
    // the new folder, then restart into it. The servers keep running while the launcher restarts.
    private async Task ApplyLauncherUpdateAsync(LauncherRelease release)
    {
        if (!await Dialogs.Ask(this,
                $"A new launcher is available ({LauncherSelfUpdate.RunningVersion()}  ->  {release.Version}).\n\n" +
                "Download it and restart the launcher now? A running server keeps running.",
                DialogIcon.Question, DialogResult.Yes))
            return;

        SetBusy(true);
        SetStage($"Updating the launcher to {release.Version} ...", 0);
        var progress = new Progress<double>(v => Progress.Value = v);
        try
        {
            var staged = await _launcherUpdate.StageAsync(release, progress, UiLog);
            SetStage("Restarting the launcher ...", 1);
            LauncherSelfUpdate.StartFinish(staged);
            Close();
        }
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
            await Dialogs.Warn(this, "Could not check for updates:\n" + error);
        else if (_pendingUpdate == null && _pendingLauncher == null)
            await Dialogs.Info(this, "You are up to date.");
    }

    private void ShowPendingUpdates()
    {
        var parts = new List<string>();
        if (_pendingUpdate != null) parts.Add("Update available: " + _pendingUpdate.LatestTag);
        if (_pendingLauncher != null) parts.Add("New launcher: " + _pendingLauncher.Version);
        UpdateText.Text = string.Join("   ", parts);
        UpdateButtonText.Text = parts.Count > 0 ? "Update now" : "Check for updates";
    }

    // Once per install: offer a desktop shortcut and an applications menu entry.
    private async Task OfferDesktopShortcut()
    {
        if (_paths.IsSourceCheckout || !LauncherSelfUpdate.SamePath(Environment.ProcessPath, _paths.AppExe)) return;
        if (File.Exists(_paths.ShortcutOfferedMarker)) return;
        try { File.WriteAllText(_paths.ShortcutOfferedMarker, DateTime.Now.ToString("s")); } catch { return; }

        var link = Shortcut.DesktopPath();
        if (File.Exists(link)) return;
        if (!await Dialogs.Ask(this,
                "The launcher lives in the LivingWorldLauncher folder of your server.\n\nPut a \"Living World\" shortcut on your desktop and in your applications menu?",
                DialogIcon.Question, DialogResult.Yes))
            return;
        try
        {
            Shortcut.Create(link, _paths.AppExe, _paths.AppDir, "Living World Launcher", _paths.IconPngPath);
            Log("Desktop shortcut and menu entry created.");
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
            NewsList.ItemsSource = items.Select(n => new NewsView(
                n.Title,
                string.IsNullOrWhiteSpace(n.Body) ? "(no notes)" : n.Body,
                n.Date?.ToLocalTime().ToString("d MMM yyyy") ?? "")).ToList();
            NewsEmpty.IsVisible = false;
        }
        catch (Exception ex)
        {
            ShowNewsMessage("News is offline right now (" + ex.Message + "). You can still play.");
        }
    }

    public sealed record NewsView(string Title, string Body, string DateText);

    private void ShowNewsMessage(string text)
    {
        NewsList.ItemsSource = null;
        NewsEmpty.Text = text;
        NewsEmpty.IsVisible = true;
    }

    // ---- status -----------------------------------------------------------

    // Checks the four ports in parallel on the thread pool and applies the result on the UI
    // thread. Only one refresh runs at a time; a request that arrives meanwhile is queued.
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

                var dbTask = Task.Run(() => Ports.IsListening(_cfg.DbPortNumber));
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

    // The title bar pill: green when the game server answers, gold while the launcher is
    // starting, stopping or updating, grey when nothing runs.
    private void ShowStatusPill(bool game, bool anyServer)
    {
        string text;
        SolidColorBrush color;
        if (_busy) { text = "Working"; color = DotBusy; }
        else if (game) { text = "Server running"; color = DotOn; }
        else if (anyServer) { text = "Server starting"; color = DotBusy; }
        else { text = "Server offline"; color = DotOff; }
        StatusPillText.Text = text;
        StatusPillText.Foreground = color == DotOff ? Dialogs.Res("InkDim") : color;
        StatusPillDot.Background = color;
        StatusPillDot.BoxShadow = color == DotOff
            ? default
            : new BoxShadows(new BoxShadow { Blur = 10, Color = Color.FromArgb(0xE6, color.Color.R, color.Color.G, color.Color.B) });
    }

    // Uptime, players and living bots from the game server's server-center.json.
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

    // PopulationSize from the Living Population module, or 0 when the module or the key is missing.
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

    private static void SetDot(Ellipse dot, TextBlock label, bool on)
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
