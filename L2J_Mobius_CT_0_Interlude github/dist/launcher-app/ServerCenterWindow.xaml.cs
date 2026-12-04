using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using Microsoft.Win32;
using LivingWorld.Core;

namespace LivingWorld;

public partial class ServerCenterWindow : Window
{
    private sealed class Service(string directory)
    {
        public string Directory { get; } = directory;
        public ServerLogTail Tail { get; } = new(directory);
        public ServerLogView View { get; } = new();
        public ServerMetrics? Metrics { get; set; }
    }

    private readonly LauncherPaths _paths;
    private readonly Service _game;
    private readonly Service _login;
    private Service _selected;
    private readonly DispatcherTimer _timer;
    private bool _refreshing;
    private bool _closed;
    private bool _selecting;
    private IReadOnlyList<ServerLogEntry> _shown = Array.Empty<ServerLogEntry>();

    public ServerCenterWindow(LauncherPaths paths)
    {
        InitializeComponent();
        _paths = paths;
        _game = new(paths.GameDir);
        _login = new(paths.LoginDir);
        _selected = _game;
        GameButton.Click += (_, _) => Select(_game);
        LoginButton.Click += (_, _) => Select(_login);
        SearchBox.TextChanged += (_, _) => ChangeFilter();
        LevelBox.SelectionChanged += (_, _) => ChangeFilter();
        PauseButton.Click += (_, _) => { _selected.View.TogglePause(); RenderLogs(); };
        CollectButton.Click += async (_, _) => await CollectLogsAsync();
        CommandBindings.Add(new CommandBinding(ApplicationCommands.Copy, (_, _) =>
        {
            var selected = LogList.SelectedItems.Cast<ServerLogEntry>().OrderBy(e => Array.IndexOf(_shown.ToArray(), e));
            try { Clipboard.SetText(string.Join(Environment.NewLine, selected.Select(e => $"{e.Time} {e.Level} {e.Message}"))); }
            catch (System.Runtime.InteropServices.COMException) { ViewStatus.Text = "Clipboard is busy. Try copying again."; }
        }, (_, e) => e.CanExecute = LogList.SelectedItems.Count > 0));
        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _timer.Tick += async (_, _) => await RefreshAsync();
        Loaded += async (_, _) => { _timer.Start(); await RefreshAsync(); };
        Closed += (_, _) => { _closed = true; _timer.Stop(); };
        Select(_game);
    }

    private void Select(Service service)
    {
        _selected = service;
        _selecting = true;
        SearchBox.Text = service.View.Search;
        foreach (ComboBoxItem item in LevelBox.Items)
            if ((string)item.Tag == service.View.Level) LevelBox.SelectedItem = item;
        _selecting = false;
        bool game = service == _game;
        ServiceTitle.Text = game ? "Game server" : "Login server";
        ServiceDetail.Text = game ? "World activity and runtime logs" : "Authentication and server connections";
        GameButton.Background = Brush(game ? "#29352B" : "#132121");
        LoginButton.Background = Brush(game ? "#132121" : "#29352B");
        RenderMetrics();
        RenderLogs();
    }

    private void ChangeFilter()
    {
        if (_selecting) return;
        _selected.View.Search = SearchBox.Text;
        _selected.View.Level = (string)((ComboBoxItem)LevelBox.SelectedItem).Tag;
        RenderLogs();
    }

    private async Task RefreshAsync()
    {
        if (_refreshing || _closed) return;
        _refreshing = true;
        try
        {
            // Disk and process inspection stay off the UI dispatcher.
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
        var dlg = new SaveFileDialog
        {
            Title = "Save logs for a bug report",
            FileName = ServerLogs.SuggestedReportName(),
            Filter = "Log archive (*.zip)|*.zip",
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
        };
        if (dlg.ShowDialog(this) != true) return;
        var target = dlg.FileName;
        var version = System.IO.File.Exists(_paths.VersionPath) ? System.IO.File.ReadAllText(_paths.VersionPath).Trim() : "";

        CollectButton.IsEnabled = false;
        try
        {
            int count = await Task.Run(() => ServerLogs.CollectForReport(_paths, target, version));
            if (_closed) return;
            if (count == 0)
                MessageBox.Show(this, "No server logs were found yet. Start the servers from the launcher first.",
                    "Living Worlds", MessageBoxButton.OK, MessageBoxImage.Information);
            else
                MessageBox.Show(this, $"Saved {count} log file(s) to:\n\n{target}\n\nAttach this file to your bug report.",
                    "Living Worlds", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (Exception ex)
        {
            if (!_closed)
                MessageBox.Show(this, "Could not collect the logs: " + ex.Message, "Living Worlds", MessageBoxButton.OK, MessageBoxImage.Warning);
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
        ServiceState.Foreground = Brush(_selected.Metrics == null ? "#8FA79E" : _selected.Metrics.Ready ? "#7FC79B" : "#D9B45A");
        PlayersValue.Text = _game.Metrics?.Players?.ToString() ?? "--";
        LivingBotsValue.Text = _game.Metrics?.LivingBots?.ToString() ?? "--";
        var metrics = _selected.Metrics;
        HeapValue.Text = metrics == null ? "--" : $"{Memory(metrics.HeapUsed)} / {Memory(metrics.HeapMax)}";
        var uptime = TimeSpan.FromMilliseconds(metrics?.UptimeMs ?? 0);
        UptimeValue.Text = metrics == null ? "--" : (uptime.Days > 0 ? $"{uptime.Days}d " : "") + uptime.ToString(@"hh\:mm\:ss");
    }

    private static string Memory(long bytes) => bytes >= 1024L * 1024 * 1024 ? $"{bytes / (1024.0 * 1024 * 1024):0.#} GB" : $"{bytes / (1024.0 * 1024):0} MB";
    private static SolidColorBrush Brush(string color) => new((Color)ColorConverter.ConvertFromString(color));

    private void RenderLogs()
    {
        var view = _selected.View;
        var entries = view.Visible();
        bool changed = entries.Count != _shown.Count || !entries.SequenceEqual(_shown);
        if (changed)
        {
            _shown = entries;
            LogList.ItemsSource = entries;
            if (!view.Paused && entries.Count > 0) LogList.ScrollIntoView(entries[^1]);
        }
        PauseButton.Content = view.Paused ? "Resume view" : "Pause view";
        SearchHint.Visibility = SearchBox.Text.Length == 0 ? Visibility.Visible : Visibility.Collapsed;
        EmptyText.Visibility = entries.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        EmptyText.Text = view.Search.Length > 0 || view.Level != "ALL" ? "No matching log entries." : _selected.Tail.Error ?? "Waiting for server logs...";
        EntryCount.Text = $"{entries.Count:N0} entries | Latest {ServerLogView.Capacity:N0} retained";
        ViewStatus.Text = view.Paused ? $"View paused | {view.Pending:N0} new entries | File logging continues" : "Following logs";
    }
}
