using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Text;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using LivingWorld;
using LivingWorld.Core;

internal static class Program
{
    private static int _checks;
    private static void Check(bool condition, string message)
    {
        if (!condition) throw new Exception(message);
        _checks++;
    }

    [STAThread]
    private static void Main(string[] args)
    {
        System.Threading.SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext());
        string output = Path.GetFullPath(args[0]);
        Directory.CreateDirectory(output);
        string fixture = Path.Combine(output, "fixture-" + Guid.NewGuid().ToString("N"));
        string log = Path.Combine(fixture, "game", "log");
        Directory.CreateDirectory(log);
        Directory.CreateDirectory(Path.Combine(fixture, "login", "log"));
        string path = Path.Combine(log, "server-center.0.jsonl");
        string Line(string text, string level = "INFO") => JsonSerializer.Serialize(new { at = DateTimeOffset.Now.ToUnixTimeMilliseconds(), level, message = text }) + "\n";

        Check(ServerLogEntry.Parse("not json") == null, "Malformed lines must not crash the viewer");
        Check(ServerLogEntry.Parse("{\"at\":-1,\"level\":\"INFO\",\"message\":\"x\"}") == null, "Bad dates must be rejected");
        var tail = new ServerLogTail(Path.Combine(fixture, "game"));
        Check(tail.Read().Count == 0 && tail.Error != null, "Missing logs must show a useful waiting state");
        byte[] unicode = Encoding.UTF8.GetBytes(Line("Restock: café 补给 🧙"));
        int split = Array.IndexOf(unicode, (byte)0xF0) + 2;
        File.WriteAllBytes(path, unicode[..split]);
        Check(tail.Read().Count == 0, "Partial JSON/UTF-8 must wait for the next poll");
        using (var file = new FileStream(path, FileMode.Append)) file.Write(unicode[split..]);
        Check(tail.Read().Single().Message == "Restock: café 补给 🧙", "Split UTF-8 must round-trip");
        Check(tail.Read().Count == 0, "A second poll must not duplicate logs");
        File.AppendAllText(path, "bad json\n" + Line("Brain request timed out", "WARN"));
        Check(tail.Read().Single().Level == "WARN", "Malformed rows must not discard subsequent valid rows");
        File.Move(path, path + ".old");
        File.WriteAllText(path, Line("Rotated"));
        File.SetCreationTimeUtc(path, DateTime.UtcNow.AddSeconds(1));
        Check(tail.Read().Single().Message == "Rotated", "Rotation must pick up the new file");
        File.WriteAllText(path, Line("x"));
        Check(tail.Read().Single().Message == "x", "Truncation must restart the reader");

        var view = new ServerLogView();
        view.Append(new[] { new ServerLogEntry(0, "INFO", "Restock"), new ServerLogEntry(0, "WARN", "Potion shortage") });
        view.TogglePause();
        view.Append(new[] { new ServerLogEntry(0, "ERROR", "New error") });
        Check(view.Visible().Count == 2 && view.Pending == 1, "Pause must freeze the view while continuing ingestion");
        view.Level = "WARN"; view.Search = "POTION";
        Check(view.Visible().Single().Message == "Potion shortage", "Search and level must combine on a paused snapshot");
        view.Level = "ALL"; view.Search = ""; view.TogglePause();
        Check(view.Visible().Count == 3 && view.Pending == 0, "Resume must reveal arrivals");
        view.Append(Enumerable.Range(0, 3000).Select(i => new ServerLogEntry(i, "INFO", i.ToString())));
        Check(view.Visible().Count == ServerLogView.Capacity && view.Visible()[0].Message == "1000", "History must stay bounded");

        var metrics = new ServerMetrics(Environment.ProcessId,
            new DateTimeOffset(Process.GetCurrentProcess().StartTime.ToUniversalTime()).ToUnixTimeMilliseconds(),
            DateTimeOffset.Now.ToUnixTimeMilliseconds(), true, 9258000, 1288490188, 4294967296, 12, 184);
        string metricsPath = Path.Combine(log, "server-center.json");
        File.WriteAllText(metricsPath, JsonSerializer.Serialize(metrics));
        Check(ServerMetrics.Read(Path.Combine(fixture, "game"))?.Players == 12, "Fresh live metrics must load");
        Check(ServerMetrics.Read(Path.Combine(fixture, "game"))?.LivingBots == 184, "Living bot total must load from the bridge field");
        File.WriteAllText(metricsPath, JsonSerializer.Serialize(metrics with { LivingBots = -1 }));
        Check(ServerMetrics.Read(Path.Combine(fixture, "game")) == null, "Negative living bot counts must be rejected");
        File.WriteAllText(metricsPath, JsonSerializer.Serialize(metrics with { Updated = metrics.Updated - 20000 }));
        Check(ServerMetrics.Read(Path.Combine(fixture, "game")) == null, "Stale counts must not look live");
        File.WriteAllText(metricsPath, JsonSerializer.Serialize(metrics with { StartedMs = metrics.StartedMs - 60000 }));
        Check(ServerMetrics.Read(Path.Combine(fixture, "game")) == null, "Reused PIDs must not look live");
        File.WriteAllText(metricsPath, JsonSerializer.Serialize(metrics));

        if (args.Length > 1)
        {
            string bridgeDirectory = Path.Combine(fixture, "java-bridge");
            Directory.CreateDirectory(bridgeDirectory);
            var start = new ProcessStartInfo("java") { WorkingDirectory = bridgeDirectory, UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
            foreach (string arg in new[] { "-Dlivingworld.serverCenter=true", "-cp", args[1], "BridgeProbe" }) start.ArgumentList.Add(arg);
            using var java = Process.Start(start) ?? throw new Exception("Could not start isolated Java bridge probe");
            ServerMetrics? live = null;
            var until = Stopwatch.StartNew();
            while (until.ElapsedMilliseconds < 5000 && !java.HasExited)
            {
                live = ServerMetrics.Read(bridgeDirectory);
                if (live?.Players == 3) break;
                System.Threading.Thread.Sleep(50);
            }
            Check(live?.LivingBots == 17 && live.Pid == java.Id, "Native reader must accept real Java process timestamps and metrics");
            Check(new ServerLogTail(bridgeDirectory).Read().Count == 3, "Native reader must consume the actual Java journal while the server writes it");
            Check(java.WaitForExit(7000), "Isolated Java probe must exit normally");
            Check(ServerMetrics.Read(bridgeDirectory) == null, "Stopped Java metrics must disappear immediately, even before the freshness timeout");
        }

        // Log housekeeping: trim numbered logs past the last five, never Living Population state, and zip a bug report.
        string housekeeping = Path.Combine(output, "logs-" + Guid.NewGuid().ToString("N"));
        string houseGame = Path.Combine(housekeeping, "game", "log");
        Directory.CreateDirectory(Path.Combine(houseGame, "GMAudit"));
        Directory.CreateDirectory(Path.Combine(housekeeping, "login", "log"));
        foreach (string name in new[] { "java0.log", "java4.log", "java5.log", "java19.log", "error12.log", "chat9.log", "error1.log", "LivingPopulation.json", "LivingPopulation-townstock.json", "olympiad.csv" })
            File.WriteAllText(Path.Combine(houseGame, name), name);
        File.WriteAllBytes(Path.Combine(houseGame, "GMAudit", "GM.txt"), new byte[ServerLogs.GmAuditLimit + 1]);
        var housePaths = new LauncherPaths(housekeeping);
        ServerLogs.TrimOldRuns(housePaths, _ => { });
        string[] left = Directory.GetFiles(houseGame).Select(Path.GetFileName).OrderBy(n => n).ToArray()!;
        Check(left.SequenceEqual(new[] { "error1.log", "java0.log", "java4.log", "LivingPopulation-townstock.json", "LivingPopulation.json", "olympiad.csv" }.OrderBy(n => n)), "Cleanup must keep the last five files and never touch world state: " + string.Join(",", left));
        Check(File.Exists(Path.Combine(houseGame, "GMAudit", "GM.txt.1")), "Oversized GM audit files must rotate");
        string report = Path.Combine(housekeeping, "report.zip");
        using (new FileStream(Path.Combine(houseGame, "java0.log"), FileMode.Open, FileAccess.Write, FileShare.ReadWrite | FileShare.Delete))
            Check(ServerLogs.CollectForReport(housePaths, report, "v0.0.0") == 2, "Collect logs must copy the current and previous run while a log is open");
        using (var zip = System.IO.Compression.ZipFile.OpenRead(report))
            Check(zip.GetEntry("game/java0.log") != null && zip.GetEntry("game/error1.log") != null && zip.GetEntry("manifest.txt") != null, "Report zip must hold the logs and a manifest");

        File.WriteAllText(path, Line("GameServer ready. Accepting connections.") + Line("Login server connection established.") +
            Line("Living population: 184 phantoms active.") + Line("Player Aelith entered the world.") +
            Line("Party formed: 4 members, Giran region.") + Line("Brain request timed out; local fallback used.", "WARN") +
            Line("Population cycle completed in 42 ms.") + Line("World state saved successfully."));
        string loginLog = Path.Combine(fixture, "login", "log");
        File.WriteAllText(Path.Combine(loginLog, "server-center.0.jsonl"), Line("LoginServer ready. Listening on port 2106."));
        File.WriteAllText(Path.Combine(loginLog, "server-center.json"), JsonSerializer.Serialize(metrics with { Players = null, LivingBots = null, HeapUsed = 134217728, HeapMax = 536870912 }));
        var window = new ServerCenterWindow(new LauncherPaths(fixture));
        void Refresh()
        {
            Task task = (Task)typeof(ServerCenterWindow).GetMethod("RefreshAsync", BindingFlags.NonPublic | BindingFlags.Instance)!.Invoke(window, null)!;
            var frame = new DispatcherFrame();
            task.ContinueWith(_ => window.Dispatcher.BeginInvoke(() => frame.Continue = false));
            Dispatcher.PushFrame(frame);
            task.GetAwaiter().GetResult();
        }
        T Element<T>(string name) where T : FrameworkElement => (T)window.FindName(name);
        void Click(string name) => Element<Button>(name).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Refresh();
        Check(Element<ListBox>("LogList").Items.Count == 8, "Native window must render game logs");
        Check(Element<TextBlock>("PlayersValue").Text == "12", "Native window must display real metrics");
        Check(Element<TextBlock>("LivingBotsValue").Text == "184", "Native window must display the living bot total");
        Click("PauseButton");
        File.AppendAllText(path, Line("New arrival while paused"));
        Refresh();
        Check(Element<ListBox>("LogList").Items.Count == 8 && Element<TextBlock>("ViewStatus").Text.Contains("1 new"), "Native pause must keep arrivals out of the displayed view");
        Element<TextBox>("SearchBox").Text = "Brain";
        Element<ComboBox>("LevelBox").SelectedIndex = 2;
        Check(Element<ListBox>("LogList").Items.Count == 1, "Native filters must work together");
        Click("LoginButton");
        Check(Element<ListBox>("LogList").Items.Count == 1 && Element<TextBox>("SearchBox").Text == "", "Switching services must restore independent filters");
        Check(Element<TextBlock>("HeapValue").Text == "128 MB / 512 MB", "Heap must follow selected service");
        Check(Element<TextBlock>("PlayersValue").Text == "12", "Population must remain world-wide");
        Check(Element<TextBlock>("LivingBotsValue").Text == "184", "Living bot total must remain visible on the login tab");
        Click("GameButton");
        Check(Element<TextBox>("SearchBox").Text == "Brain" && (string)Element<Button>("PauseButton").Content == "Resume view", "Game pause and filters must survive service switching");
        Element<TextBox>("SearchBox").Text = "";
        Element<ComboBox>("LevelBox").SelectedIndex = 0;
        Click("PauseButton");
        Check(Element<ListBox>("LogList").Items.Count == 9, "Native resume must show the buffered arrival");

        // Render the actual WPF content without opening a desktop window or starting any server.
        var content = (FrameworkElement)window.Content;
        void Render(int width, int height, string name)
        {
            content.Measure(new Size(width, height));
            content.Arrange(new Rect(0, 0, width, height));
            content.UpdateLayout();
            var bitmap = new RenderTargetBitmap(width, height, 96, 96, PixelFormats.Pbgra32);
            bitmap.Render(content);
            var encoder = new PngBitmapEncoder(); encoder.Frames.Add(BitmapFrame.Create(bitmap));
            using var file = File.Create(Path.Combine(output, name)); encoder.Save(file);
        }
        Render(1080, 660, "server-center.png");
        Render(760, 480, "server-center-minimum.png");
        window.Close();
        Console.WriteLine($"PASS: {_checks} server-center checks; native WPF previews in {output}");
    }
}
