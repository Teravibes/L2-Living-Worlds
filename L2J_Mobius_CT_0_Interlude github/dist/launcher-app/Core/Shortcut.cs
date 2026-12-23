using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;
using System.Text;

namespace LivingWorld.Core;

// Creates a normal Windows shortcut (.lnk) through the shell's own IShellLink interface.
// Used once, after asking, so the launcher in LivingWorldLauncher\ is easy to find.
public static class Shortcut
{
    public static string DesktopPath() =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
            Platform.IsWindows ? "Living World.lnk" : "living-world.desktop");

    public static void Create(string lnkPath, string target, string workingDir, string description, string? iconPath = null)
    {
        if (!Platform.IsWindows)
        {
            CreateDesktopEntry(lnkPath, target, workingDir, description, iconPath);
            return;
        }
        var link = (IShellLinkW)new ShellLink();
        link.SetPath(target);
        link.SetWorkingDirectory(workingDir);
        link.SetDescription(description);
        link.SetIconLocation(target, 0);
        ((IPersistFile)link).Save(lnkPath, true);
        Marshal.ReleaseComObject(link);
    }

    // Linux: a freedesktop .desktop entry, written to the given path (the desktop) and to the
    // applications menu, so the launcher shows up in the menu and the app search too.
    private static void CreateDesktopEntry(string path, string target, string workingDir, string description, string? iconPath)
    {
        static string Quote(string v) => v.IndexOfAny(new[] { ' ', '"', '\\', '$', '`' }) < 0
            ? v
            : "\"" + v.Replace("\\", "\\\\").Replace("\"", "\\\"").Replace("$", "\\$").Replace("`", "\\`") + "\"";

        var text = new StringBuilder()
            .Append("[Desktop Entry]\n")
            .Append("Type=Application\n")
            .Append("Name=Living World\n")
            .Append("Comment=").Append(description).Append('\n')
            .Append("Exec=").Append(Quote(target)).Append('\n')
            .Append("Path=").Append(workingDir).Append('\n')
            .Append(iconPath != null && File.Exists(iconPath) ? "Icon=" + iconPath + "\n" : "")
            .Append("Terminal=false\n")
            .Append("Categories=Game;\n")
            .Append("StartupWMClass=LivingWorld\n")
            .ToString();

        var menuDir = Path.Combine(
            Environment.GetEnvironmentVariable("XDG_DATA_HOME") is { Length: > 0 } x
                ? x
                : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), ".local", "share"),
            "applications");
        foreach (var file in new[] { path, Path.Combine(menuDir, "living-world.desktop") })
        {
            var dir = Path.GetDirectoryName(file);
            if (string.IsNullOrEmpty(dir)) continue;
            Directory.CreateDirectory(dir);
            File.WriteAllText(file, text);
            Platform.MakeExecutable(file); // desktops only start entries marked executable
        }
        // GNOME also wants a desktop file marked trusted before it starts it; best effort.
        var gio = Platform.FindOnPath("gio");
        if (gio != null)
        {
            try
            {
                var psi = new System.Diagnostics.ProcessStartInfo { FileName = gio, UseShellExecute = false, CreateNoWindow = true };
                foreach (var a in new[] { "set", path, "metadata::trusted", "true" }) psi.ArgumentList.Add(a);
                System.Diagnostics.Process.Start(psi)?.WaitForExit(3000);
            }
            catch { /* not GNOME */ }
        }
    }

    [ComImport, Guid("00021401-0000-0000-C000-000000000046")]
    private class ShellLink { }

    [ComImport, InterfaceType(ComInterfaceType.InterfaceIsIUnknown), Guid("000214F9-0000-0000-C000-000000000046")]
    private interface IShellLinkW
    {
        void GetPath([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszFile, int cchMaxPath, IntPtr pfd, int fFlags);
        void GetIDList(out IntPtr ppidl);
        void SetIDList(IntPtr pidl);
        void GetDescription([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszName, int cchMaxName);
        void SetDescription([MarshalAs(UnmanagedType.LPWStr)] string pszName);
        void GetWorkingDirectory([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszDir, int cchMaxPath);
        void SetWorkingDirectory([MarshalAs(UnmanagedType.LPWStr)] string pszDir);
        void GetArguments([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszArgs, int cchMaxPath);
        void SetArguments([MarshalAs(UnmanagedType.LPWStr)] string pszArgs);
        void GetHotkey(out short pwHotkey);
        void SetHotkey(short wHotkey);
        void GetShowCmd(out int piShowCmd);
        void SetShowCmd(int iShowCmd);
        void GetIconLocation([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszIconPath, int cchIconPath, out int piIcon);
        void SetIconLocation([MarshalAs(UnmanagedType.LPWStr)] string pszIconPath, int iIcon);
        void SetRelativePath([MarshalAs(UnmanagedType.LPWStr)] string pszPathRel, int dwReserved);
        void Resolve(IntPtr hwnd, int fFlags);
        void SetPath([MarshalAs(UnmanagedType.LPWStr)] string pszFile);
    }
}
