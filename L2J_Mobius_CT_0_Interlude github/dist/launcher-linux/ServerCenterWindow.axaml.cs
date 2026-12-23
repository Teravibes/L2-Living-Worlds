using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;
using Avalonia.Controls;
using Avalonia.Data.Converters;
using Avalonia.Input;
using Avalonia.Media;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using LivingWorld.Core;

namespace LivingWorld;

// The unified login/game log viewer and live metrics, as in launcher-app/ServerCenterWindow.
// All the reading and filtering is the shared Core (ServerLogTail, ServerLogView, ServerMetrics).
public partial class ServerCenterWindow : Window
{
    private sealed class Service(string directory)
    {
        public string Directory { get; } = directory;
        public ServerLogTail Tail { get; } = new(directory);
        public ServerLogView View { get; } = new();
        public ServerMetrics? Metrics { get; set; }
    }

    public static readonly FuncValueConverter<string?, IBrush> LevelBrush = new(level => level switch
    {
        "WARN" => new SolidColorBrush(Color.Parse("#D9B45A")),
        "ERROR" => new SolidColorBrush(Color.Parse("#E6A294")),
        "DEBUG" => new SolidColorBrush(Color.Parse("#8FA79E")),
        _ => new SolidColorBrush(Color.Parse("#7FC79B")),
    });

    private readonly LauncherPaths _paths;
    private readonly Service _game;
    private readonly Service _login;
    private Service _selected;
    private readonly DispatcherTimer _timer;
    private bool _refreshing;
    private bool _closed;
    private bool _selecting;
    private IReadOnlyList<ServerLogEntry> _shown = Array.Empty<ServerLogEntry>();

    public ServerCenterWindow() : this(LauncherPaths.Discover()) { }

    public ServerCenterWindow(LauncherPaths paths)
    {
        InitializeComponent();
        _paths = paths;
        _game = new(paths.GameDir);
        _login = new(paths.LoginDir);
        _selected = _game;
        try { Icon = new WindowIcon(Avalonia.Platform.AssetLoader.Open(new Uri("avares://LivingWorld/Assets/launcher.png"))); } catch { }
        GameButton.Click += (_, _) => Select(_game);
        LoginButton.Click += (_, _) => Select(_login);
        SearchBox.TextChanged += (_, _) => ChangeFilter();
        LevelBox.SelectionChanged += (_, _) => ChangeFilter();
        PauseButton.Click += (_, _) => { _selected.View.TogglePause(); RenderLogs(); };
        CollectButton.Click += async (_, _) => await CollectLogsAsync();
        LogList.KeyDown += async (_, e) =>
        {
            if (e.Key == Key.C && e.KeyModifiers.HasFlag(KeyModifiers.Control)) await CopySelectedAsync();
        };
        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _timer.Tick += async (_, _) => await RefreshAsync();
        Opened += async (_, _) => { _timer.Start(); await RefreshAsync(); };
        Closed += (_, _) => { _closed = true; _timer.Stop(); };
        Select(_game);
    }

    private async Task CopySelectedAsync()
    {
        var shown = _shown.ToList();
        var selected = LogList.SelectedItems?.Cast<ServerLogEntry>().OrderBy(e => shown.IndexOf(e)).ToList();
        if (selected == null || selected.Count == 0 || Clipboard == null) return;
        try { await Clipboard.SetTextAsync(string.Join(Environment.NewLine, selected.Select(e => $"{e.Time} {e.Level} {e.Message}"))); }
        catch { ViewStatus.Text = "Clipboard is busy. Try copying again."; }
    }

    private void Select(Service service)
    {
        _selected = service;
        _selecting = true;
        SearchBox.Text = service.View.Search;
        foreach (var item in LevelBox.Items.OfType<ComboBoxItem>())
            if ((string?)item.Tag == service.View.Level) LevelBox.SelectedItem = item;
        _selecting = false;
        bool game = service == _game;
        ServiceTitle.Text = game ? "Game server" : "Login server";
        ServiceDetail.Text = game ? "World activity and runtime logs" : "Authentication and server connections";
        GameButton.Classes.Set("selected", game);
        LoginButton.Classes.Set("selected", !game);
        RenderMetrics();
        RenderLogs();
    }

    private void ChangeFilter()
    {
        if (_selecting) return;
        _selected.View.Search = SearchBox.Text ?? "";
        _selected.View.Level = (string?)(LevelBox.SelectedItem as ComboBoxItem)?.Tag ?? "ALL";
        RenderLogs();
    }

    private async Task RefreshAsync()
    {
        if (_refreshing || _closed) return;
        _refreshing = true;
        try
        {
            var snapshots = await Task.Run(() => new[] { _game, _login }.Select(s =>
                (Service: s, Metrics: ServerMetrics.Read(s.Directory), Entries: s.Tail.Read())).ToArray());
            if (_closed) return;
            foreach (var snapshot in snapshots)
            {
                snapshot.Service.Metrics = snapshot.Metrics;
                snapshot.Service.View.Append(snapshot.Entries);
            }
            RenderMetrics();
            RenderLogs();
        }
        finally { _refreshing = false; }
    }

    // Zips both servers' current and previous run for a bug report. The servers keep running.
    private async Task CollectLogsAsync()
    {
        var desktop = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
        var file = await StorageProvider.SaveFilePickerAsync(new FilePickerSaveOptions
        {
            Title = "Save logs for a bug report",
            SuggestedFileName = ServerLogs.SuggestedReportName(),
            DefaultExtension = "zip",
            FileTypeChoices = new[] { new FilePickerFileType("Log archive") { Patterns = new[] { "*.zip" } } },
            SuggestedStartLocation = System.IO.Directory.Exists(desktop) ? await StorageProvider.TryGetFolderFromPathAsync(desktop) : null,
        });
        var target = file?.TryGetLocalPath();
        if (target == null) return;
        var version = System.IO.File.Exists(_paths.VersionPath) ? System.IO.File.ReadAllText(_paths.VersionPath).Trim() : "";

        CollectButton.IsEnabled = false;
        try
        {
            int count = await Task.Run(() => ServerLogs.CollectForReport(_paths, target, version));
            if (_closed) return;
            if (count == 0)
                await Dialogs.Info(this, "No server logs were found yet. Start the servers from the launcher first.");
            else
                await Dialogs.Info(this, $"Saved {count} log file(s) to:\n\n{target}\n\nAttach this file to your bug report.");
        }
        catch (Exception ex)
        {
            if (!_closed) await Dialogs.Warn(this, "Could not collect the logs: " + ex.Message);
        }
        finally
        {
            if (!_closed) CollectButton.IsEnabled = true;
        }
    }

    private static string State(Service service) => service.Metrics is not { } m ? "Offline / no live data" : m.Ready ? "Running" : "Starting";

    private void RenderMetrics()
    {
        GameState.Text = State(_game);
        LoginState.Text = State(_login);
        ServiceState.Text = State(_selected);
        ServiceState.Foreground = new SolidColorBrush(Color.Parse(_selected.Metrics == null ? "#8FA79E" : _selected.Metrics.Ready ? "#7FC79B" : "#D9B45A"));
        PlayersValue.Text = _game.Metrics?.Players?.ToString() ?? "--";
        LivingBotsValue.Text = _game.Metrics?.LivingBots?.ToString() ?? "--";
        var metrics = _selected.Metrics;
        HeapValue.Text = metrics == null ? "--" : $"{Memory(metrics.HeapUsed)} / {Memory(metrics.HeapMax)}";
        var uptime = TimeSpan.FromMilliseconds(metrics?.UptimeMs ?? 0);
        UptimeValue.Text = metrics == null ? "--" : (uptime.Days > 0 ? $"{uptime.Days}d " : "") + uptime.ToString(@"hh\:mm\:ss");
    }

    private static string Memory(long bytes) => bytes >= 1024L * 1024 * 1024 ? $"{bytes / (1024.0 * 1024 * 1024):0.#} GB" : $"{bytes / (1024.0 * 1024):0} MB";

    private void RenderLogs()
    {
        var view = _selected.View;
        var entries = view.Visible();
        bool changed = entries.Count != _shown.Count || !entries.SequenceEqual(_shown);
        if (changed)
        {
            _shown = entries;
            LogList.ItemsSource = entries;
            if (!view.Paused && entries.Count > 0) LogList.ScrollIntoView(entries.Count - 1);
        }
        PauseButton.Content = view.Paused ? "Resume view" : "Pause view";
        EmptyText.IsVisible = entries.Count == 0;
        EmptyText.Text = view.Search.Length > 0 || view.Level != "ALL" ? "No matching log entries." : _selected.Tail.Error ?? "Waiting for server logs...";
        EntryCount.Text = $"{entries.Count:N0} entries | Latest {ServerLogView.Capacity:N0} retained";
        ViewStatus.Text = view.Paused ? $"View paused | {view.Pending:N0} new entries | File logging continues" : "Following logs";
    }
}
