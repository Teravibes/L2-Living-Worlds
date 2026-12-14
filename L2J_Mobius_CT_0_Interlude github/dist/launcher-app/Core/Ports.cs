using System;
using System.Linq;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Threading;

namespace LivingWorld.Core;

// Loopback TCP probes used by boot/stop waits (same 600 ms connect timeout the
// PowerShell launcher used), and a listener check for the live status lights.
public static class Ports
{
    public const int Database = 3306;
    public const int Login = 2106;
    public const int Game = 7777;
    public const int Brain = 5000;

    public static bool IsOpen(int port, int timeoutMs = 600)
    {
        try
        {
            using var client = new TcpClient();
            var ar = client.BeginConnect("127.0.0.1", port, null, null);
            if (ar.AsyncWaitHandle.WaitOne(timeoutMs) && client.Connected)
            {
                client.EndConnect(ar);
                return true;
            }
            return false;
        }
        catch { return false; }
    }

    // True when something on this PC listens on the port. It reads the Windows TCP
    // table and opens no connection, so the status lights, which refresh every
    // 2 seconds, no longer make MariaDB log "Aborted connection ... closed normally
    // without authentication" to the Windows event log on every refresh.
    // Falls back to a connect probe only if the table cannot be read.
    public static bool IsListening(int port)
    {
        try
        {
            return IPGlobalProperties.GetIPGlobalProperties()
                .GetActiveTcpListeners()
                .Any(ep => ep.Port == port);
        }
        catch { return IsOpen(port); }
    }

    public static bool WaitOpen(int port, int timeoutSec, Func<bool>? cancelled = null)
    {
        for (int i = 0; i < timeoutSec; i++)
        {
            if (cancelled?.Invoke() == true) return false;
            if (IsOpen(port)) return true;
            Thread.Sleep(1000);
        }
        return false;
    }

    public static bool WaitClosed(int port, int timeoutSec)
    {
        for (int i = 0; i < timeoutSec; i++)
        {
            if (!IsOpen(port)) return true;
            Thread.Sleep(1000);
        }
        return false;
    }
}
