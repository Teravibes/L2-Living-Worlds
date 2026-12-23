namespace LivingWorld.Core;

// A snapshot of launcher.ini, with the same keys and defaults the PowerShell
// launcher used. Loaded fresh whenever the launcher needs current settings.
public sealed class Config
{
    public string JavaHome = "";

    public string DbHost = "localhost";
    public string DbPort = "3306";
    public string DbUser = "root";
    public string DbPassword = "";
    public string Database = "l2jmobiusinterlude";
    public string MysqlBin = DefaultMysqlBin;
    public string DataDir = "";
    public bool AutoStartMysql = true;
    public string BindAddress = DefaultBindAddress;

    public bool StartLogin = true;
    public bool StartGame = true;
    public bool StartBrain = false;

    public string ClientExe = "";
    public bool LaunchClient = false;
    // Linux only: the command that runs the Windows game client (ClientExe is added at the end).
    public string ClientRunWith = DefaultClientRunWith;

    public static Config Load(Ini ini) => new()
    {
        JavaHome = NativePath(ini.Get("java", "JavaHome", ""), ""),

        DbHost = ini.Get("database", "Host", "localhost"),
        DbPort = ini.Get("database", "Port", "3306"),
        DbUser = ini.Get("database", "User", "root"),
        DbPassword = ini.Get("database", "Password", ""),
        Database = ini.Get("database", "Database", "l2jmobiusinterlude"),
        MysqlBin = NativePath(ini.Get("database", "MysqlBin", DefaultMysqlBin), DefaultMysqlBin),
        DataDir = NativePath(ini.Get("database", "DataDir", ""), ""),
        AutoStartMysql = ini.GetBool("database", "AutoStartMysql", true),
        BindAddress = ini.Get("database", "BindAddress", DefaultBindAddress).Trim(),

        StartLogin = ini.GetBool("servers", "StartLogin", true),
        StartGame = ini.GetBool("servers", "StartGame", true),
        StartBrain = ini.GetBool("servers", "StartBrain", false),

        ClientExe = ini.Get("client", "ClientExe", ""),
        LaunchClient = ini.GetBool("client", "LaunchClient", false),
        ClientRunWith = ini.Get("client", "RunWith", DefaultClientRunWith).Trim(),
    };

    // The bundled MariaDB listens only on this machine by default (IPv4 and IPv6 loopback, so "localhost" works either way).
    // BindAddress=* in launcher.ini lets it listen on every network interface, as before.
    public const string DefaultBindAddress = "127.0.0.1,::1";

    // Where the database programs are when launcher.ini does not say: XAMPP on Windows, the
    // system packages on Linux.
    // A launcher.ini carried over from a Windows install can hold paths such as C:\xampp\mysql\bin.
    // On Linux such a drive path can never be right, so the Linux default is used instead.
    static string NativePath(string value, string fallback)
    {
        if (Platform.IsWindows) return value;
        var v = value.Trim();
        return v.Length >= 2 && v[1] == ':' && char.IsLetter(v[0]) ? fallback : value;
    }

    public static string DefaultMysqlBin => Platform.IsWindows ? @"C:\xampp\mysql\bin" : "/usr/bin";

    public static string DefaultClientRunWith => Platform.IsWindows ? "" : "wine";

    public bool BundledDb => !string.IsNullOrEmpty(DataDir);
    public int DbPortNumber => int.TryParse(DbPort, out var p) ? p : 3306;
}
