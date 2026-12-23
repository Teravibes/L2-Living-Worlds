using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;
using Avalonia.Controls;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using LivingWorld.Core;

namespace LivingWorld;

// The config editor (tools/l2admin) for Linux. The Windows launcher shows it in a WebView2
// window and answers its file requests itself (ConfigEditorWindow); Linux has no WebView2, so
// this serves the editor from a small web server inside the launcher and opens it in the
// player's own browser. The page gets the same file bridge as on Windows: webview-shim.js gives
// native-bridge.js its chrome.webview, and every request comes back here.
//
// Safety: the server listens on 127.0.0.1 only, on a random port, and every address carries a
// random secret for this run, so neither another computer nor a web page the player has open
// can reach it. File requests are limited to the server folder and to folders and files the
// player picked in the editor's own pickers. The server stops when the launcher closes.
public sealed class ConfigEditorServer : IDisposable
{
    private readonly LauncherPaths _paths;
    private readonly Window _owner;
    private readonly string _token = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
    private readonly List<string> _allowedRoots = new();
    private HttpListener? _listener;
    private int _port;

    public ConfigEditorServer(LauncherPaths paths, Window owner)
    {
        _paths = paths;
        _owner = owner;
        _allowedRoots.Add(Path.GetFullPath(paths.DistDir));
    }

    // Starts the server once and returns the editor's address.
    public string Start()
    {
        if (_listener == null)
        {
            _port = FreePort();
            _listener = new HttpListener();
            _listener.Prefixes.Add($"http://127.0.0.1:{_port}/");
            _listener.Start();
            _ = Task.Run(AcceptLoop);
        }
        return $"http://127.0.0.1:{_port}/{_token}/";
    }

    private static int FreePort()
    {
        var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        int port = ((IPEndPoint)probe.LocalEndpoint).Port;
        probe.Stop();
        return port;
    }

    private async Task AcceptLoop()
    {
        while (_listener is { IsListening: true } listener)
        {
            HttpListenerContext ctx;
            try { ctx = await listener.GetContextAsync(); }
            catch { return; }
            _ = Task.Run(() => Handle(ctx));
        }
    }

    private async Task Handle(HttpListenerContext ctx)
    {
        var req = ctx.Request;
        var res = ctx.Response;
        try
        {
            // Only this computer, only the address the launcher handed out (a page elsewhere
            // reaching 127.0.0.1 through a renamed host is turned away by the Host check).
            var host = req.Headers["Host"] ?? "";
            if (!IPAddress.IsLoopback(req.RemoteEndPoint.Address) ||
                (host != $"127.0.0.1:{_port}" && host != $"localhost:{_port}"))
            {
                Send(res, 403, "text/plain", "Forbidden");
                return;
            }

            var path = req.Url?.AbsolutePath ?? "/";
            var prefix = "/" + _token + "/";
            if (!path.StartsWith(prefix, StringComparison.Ordinal))
            {
                Send(res, 404, "text/plain", "Not found");
                return;
            }
            var rest = Uri.UnescapeDataString(path[prefix.Length..]);

            if (rest == "bridge")
            {
                // A page from another site never gets here: it does not know the token, and a
                // browser marks its requests with its own Origin.
                var origin = req.Headers["Origin"];
                bool foreign = !string.IsNullOrEmpty(origin) && origin != "http://127.0.0.1:" + _port && origin != "http://localhost:" + _port;
                if (req.HttpMethod != "POST" || foreign || req.Headers["X-LW-Token"] != _token)
                {
                    Send(res, 403, "text/plain", "Forbidden");
                    return;
                }
                string body;
                using (var reader = new StreamReader(req.InputStream, Encoding.UTF8))
                    body = await reader.ReadToEndAsync();
                var reply = await Bridge(body);
                Send(res, 200, "application/json", reply);
                return;
            }

            if (req.HttpMethod != "GET")
            {
                Send(res, 405, "text/plain", "Method not allowed");
                return;
            }
            if (rest.Length == 0 || rest == "index.html")
            {
                Send(res, 200, "text/html; charset=utf-8", IndexHtml());
                return;
            }
            ServeStatic(res, rest);
        }
        catch (Exception ex)
        {
            try { Send(res, 500, "text/plain", ex.Message); } catch { /* client gone */ }
        }
    }

    // index.html with the shim, the bridge and the game folder handoff put in front of every
    // page script, as the Windows window does with AddScriptToExecuteOnDocumentCreatedAsync.
    private string IndexHtml()
    {
        var html = File.ReadAllText(_paths.L2AdminIndex);
        var shim = ReadResource("webview-shim.js").Replace("__LW_TOKEN__", _token);
        var bridge = File.ReadAllText(_paths.L2AdminBridge);
        var gameDir = Directory.Exists(_paths.GameDir) ? _paths.GameDir : null;
        var inject =
            "<script>\n" + shim + "\n</script>\n" +
            "<script>\n" + bridge + "\n</script>\n" +
            "<script>window.__l2native && (window.__l2native.gameDir = " + JsonSerializer.Serialize(gameDir) + ");</script>\n";
        var head = html.IndexOf("<head", StringComparison.OrdinalIgnoreCase);
        var headEnd = head >= 0 ? html.IndexOf('>', head) : -1;
        return headEnd >= 0 ? html.Insert(headEnd + 1, "\n" + inject) : inject + html;
    }

    private static readonly Dictionary<string, string> Types = new(StringComparer.OrdinalIgnoreCase)
    {
        [".js"] = "text/javascript; charset=utf-8",
        [".css"] = "text/css; charset=utf-8",
        [".png"] = "image/png",
        [".webp"] = "image/webp",
        [".jpg"] = "image/jpeg",
        [".svg"] = "image/svg+xml",
        [".json"] = "application/json",
        [".html"] = "text/html; charset=utf-8",
    };

    // The editor's own files next to index.html (item icons, world map), nothing outside it.
    private void ServeStatic(HttpListenerResponse res, string rel)
    {
        var root = Path.GetFullPath(_paths.L2AdminDir) + Path.DirectorySeparatorChar;
        var file = Path.GetFullPath(Path.Combine(root, rel));
        if (!file.StartsWith(root, StringComparison.Ordinal) || !File.Exists(file) ||
            !Types.TryGetValue(Path.GetExtension(file), out var type))
        {
            Send(res, 404, "text/plain", "Not found");
            return;
        }
        res.StatusCode = 200;
        res.ContentType = type;
        res.Headers["Cache-Control"] = "no-store";
        var bytes = File.ReadAllBytes(file);
        res.ContentLength64 = bytes.Length;
        res.OutputStream.Write(bytes);
        res.OutputStream.Close();
    }

    private static void Send(HttpListenerResponse res, int code, string type, string text)
    {
        var bytes = Encoding.UTF8.GetBytes(text);
        res.StatusCode = code;
        res.ContentType = type;
        res.Headers["Cache-Control"] = "no-store";
        res.Headers["X-Content-Type-Options"] = "nosniff";
        res.ContentLength64 = bytes.Length;
        res.OutputStream.Write(bytes);
        res.OutputStream.Close();
    }

    private static string ReadResource(string name)
    {
        using var s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name)
                      ?? throw new InvalidOperationException("Missing resource " + name);
        using var r = new StreamReader(s);
        return r.ReadToEnd();
    }

    // ---- file bridge: the same operations as ConfigEditorWindow on Windows ------------------

    private async Task<string> Bridge(string json)
    {
        int rid = -1;
        try
        {
            var msg = JsonDocument.Parse(json).RootElement;
            rid = msg.GetProperty("rid").GetInt32();
            var op = msg.GetProperty("op").GetString();
            object? result = op switch
            {
                "pickDir" => await PickDir(),
                "pickFile" => await PickFile(),
                "list" => List(Checked(Str(msg, "path"))),
                "stat" => Stat(Checked(Str(msg, "path"))),
                "readBytes" => new Dictionary<string, object?> { ["base64"] = Convert.ToBase64String(File.ReadAllBytes(Checked(Str(msg, "path")))) },
                "writeBytes" => WriteBytes(Checked(Str(msg, "path")), Str(msg, "base64")),
                "mkdir" => Mkdir(Checked(Str(msg, "path"))),
                _ => throw new NotSupportedException("unknown op: " + op),
            };
            return JsonSerializer.Serialize(new Dictionary<string, object?> { ["rid"] = rid, ["ok"] = true, ["result"] = result });
        }
        catch (Exception ex)
        {
            var name = ex switch
            {
                NotSupportedException => "NotSupportedError",
                UnauthorizedAccessException => "NotAllowedError",
                FileNotFoundException or DirectoryNotFoundException => "NotFoundError",
                _ => "InvalidStateError",
            };
            return JsonSerializer.Serialize(new Dictionary<string, object?> { ["rid"] = rid, ["ok"] = false, ["error"] = ex.Message, ["name"] = name });
        }
    }

    private static string Str(JsonElement o, string k)
        => o.TryGetProperty(k, out var v) ? (v.GetString() ?? "") : "";

    // A path the page may touch: inside the server folder or a folder the player picked.
    private string Checked(string path)
    {
        if (string.IsNullOrEmpty(path)) throw new UnauthorizedAccessException("No path given.");
        var full = Path.GetFullPath(path);
        lock (_allowedRoots)
        {
            foreach (var root in _allowedRoots)
            {
                if (full == root || full.StartsWith(root.TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar, StringComparison.Ordinal))
                    return full;
            }
        }
        throw new UnauthorizedAccessException("The config editor may only open files in the server folder or a folder you picked.");
    }

    private void Allow(string path)
    {
        lock (_allowedRoots) _allowedRoots.Add(Path.GetFullPath(path));
    }

    private Task<object?> PickDir() => Dispatcher.UIThread.InvokeAsync<object?>(async () =>
    {
        var start = Directory.Exists(_paths.GameDir) ? await _owner.StorageProvider.TryGetFolderFromPathAsync(_paths.GameDir) : null;
        var picked = await _owner.StorageProvider.OpenFolderPickerAsync(new FolderPickerOpenOptions
        {
            Title = "Pick your server game folder (the one holding config and data)",
            AllowMultiple = false,
            SuggestedStartLocation = start,
        });
        var p = picked.FirstOrDefault()?.TryGetLocalPath();
        if (p == null) return new Dictionary<string, object?> { ["cancelled"] = true };
        Allow(p);
        return new Dictionary<string, object?> { ["path"] = p, ["name"] = LeafName(p) };
    });

    private Task<object?> PickFile() => Dispatcher.UIThread.InvokeAsync<object?>(async () =>
    {
        var picked = await _owner.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = "Pick a config file",
            AllowMultiple = false,
            FileTypeFilter = new[]
            {
                new FilePickerFileType("Config files") { Patterns = new[] { "*.ini" } },
                FilePickerFileTypes.All,
            },
        });
        var p = picked.FirstOrDefault()?.TryGetLocalPath();
        if (p == null) return new Dictionary<string, object?> { ["cancelled"] = true };
        Allow(p);
        return new Dictionary<string, object?> { ["path"] = p, ["name"] = Path.GetFileName(p) };
    });

    private static object List(string path)
    {
        var entries = new List<Dictionary<string, object?>>();
        if (Directory.Exists(path))
        {
            foreach (var d in Directory.EnumerateDirectories(path))
                entries.Add(new Dictionary<string, object?> { ["name"] = Path.GetFileName(d), ["kind"] = "directory" });
            foreach (var f in Directory.EnumerateFiles(path))
                entries.Add(new Dictionary<string, object?> { ["name"] = Path.GetFileName(f), ["kind"] = "file" });
        }
        return new Dictionary<string, object?> { ["entries"] = entries };
    }

    private static object Stat(string path)
    {
        if (File.Exists(path)) return new Dictionary<string, object?> { ["exists"] = true, ["kind"] = "file" };
        if (Directory.Exists(path)) return new Dictionary<string, object?> { ["exists"] = true, ["kind"] = "directory" };
        return new Dictionary<string, object?> { ["exists"] = false };
    }

    private static object WriteBytes(string path, string base64)
    {
        var bytes = Convert.FromBase64String(base64);
        var dir = Path.GetDirectoryName(path);
        if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
        File.WriteAllBytes(path, bytes);
        return new Dictionary<string, object?> { ["ok"] = true };
    }

    private static object Mkdir(string path)
    {
        Directory.CreateDirectory(path);
        return new Dictionary<string, object?> { ["ok"] = true };
    }

    private static string LeafName(string path)
    {
        var p = path.TrimEnd('/');
        var i = p.LastIndexOf('/');
        return i >= 0 ? p[(i + 1)..] : p;
    }

    public void Dispose()
    {
        try { _listener?.Stop(); _listener?.Close(); } catch { /* closing */ }
        _listener = null;
    }
}
