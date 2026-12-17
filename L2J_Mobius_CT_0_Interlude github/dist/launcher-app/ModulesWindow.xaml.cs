using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using LivingWorld.Core;

namespace LivingWorld;

// The Installed Modules panel. It lists what is in game\modules, lets the player
// turn a module on or off (which rewrites that module's config\module.ini and takes
// effect on the next server start), opens a module's settings (ModuleSettingsWindow),
// and removes a module by deleting its one folder.
// Modules are shown in two sections: the ones the player added (User modules) and
// the ones that ship with the server files (Core modules, named in core-modules.txt).
// It never drops database tables: player data outlives a removed module.
// When the live module catalog lists a newer published version of a user module, the card
// shows an "Update to x" button next to the version that installs it (ModuleUpdates).
public partial class ModulesWindow : Window
{
    private readonly LauncherPaths _paths;
    private readonly Modules _modules;
    private List<CatalogModule>? _catalog;
    private Dictionary<string, CatalogModule> _updates = new(StringComparer.OrdinalIgnoreCase);
    private bool _busy;

    // The catalog this window used, so the launcher can keep one it fetched here.
    public List<CatalogModule>? Catalog => _catalog;

    // catalog: the live module catalog the launcher already fetched, or null to fetch it here.
    public ModulesWindow(LauncherPaths paths, List<CatalogModule>? catalog)
    {
        InitializeComponent();
        _paths = paths;
        _modules = new Modules(paths);
        _catalog = catalog;

        TitleBar.MouseLeftButtonDown += (_, __) => { try { DragMove(); } catch { } };
        CloseButton.Click += (_, __) => { if (!_busy) Close(); };
        Closing += (_, e) => { if (_busy) e.Cancel = true; };

        RenderList();
        if (_catalog == null)
            Loaded += async (_, __) => await FetchCatalogAsync();
    }

    // The catalog may be offline: then the list simply shows no update buttons.
    private async Task FetchCatalogAsync()
    {
        try { _catalog = await ModuleUpdates.FetchCatalogAsync(); }
        catch { return; }
        RenderList();
    }

    private void RenderList()
    {
        ModuleList.Children.Clear();
        var modules = _modules.Scan();
        _updates = _catalog == null
            ? new Dictionary<string, CatalogModule>(StringComparer.OrdinalIgnoreCase)
            : ModuleUpdates.FindUpdates(modules, _catalog);
        EmptyText.Visibility = modules.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        if (modules.Count == 0)
            return;

        // An install from before core-modules.txt existed: one plain list, as before,
        // rather than guessing which modules shipped with the server.
        if (!_modules.HasCoreList)
        {
            foreach (var module in modules)
                ModuleList.Children.Add(BuildCard(module));
            return;
        }

        AddSection("User modules", "Modules you added to game\\modules yourself.",
            modules.FindAll(m => !m.Core),
            "You have not added any modules. Drop a module folder into game\\modules and it will appear here.",
            first: true);
        AddSection("Core modules", "Modules that ship with the server files.",
            modules.FindAll(m => m.Core),
            "No core modules are installed.",
            first: false);
    }

    private void AddSection(string title, string subtitle, List<ModuleInfo> modules, string emptyText, bool first)
    {
        ModuleList.Children.Add(new TextBlock
        {
            Text = title + "  (" + modules.Count + ")",
            Foreground = Res("Gold"),
            FontWeight = FontWeights.SemiBold,
            FontSize = 14,
            Margin = new Thickness(2, first ? 4 : 14, 0, 0)
        });
        ModuleList.Children.Add(new TextBlock
        {
            Text = subtitle,
            Foreground = Res("InkDim"),
            FontSize = 11.5,
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(2, 2, 0, 8)
        });

        if (modules.Count == 0)
        {
            ModuleList.Children.Add(new TextBlock
            {
                Text = emptyText,
                Foreground = Res("InkDim"),
                FontSize = 12.5,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(2, 0, 0, 10)
            });
            return;
        }

        foreach (var module in modules)
            ModuleList.Children.Add(BuildCard(module));
    }

    private UIElement BuildCard(ModuleInfo module)
    {
        var body = new StackPanel();

        // Header: name + version on the left, a state chip on the right.
        var header = new DockPanel { LastChildFill = true };
        var chip = BuildChip(module);
        DockPanel.SetDock(chip, Dock.Right);
        header.Children.Add(chip);

        var titleRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        titleRow.Children.Add(new TextBlock
        {
            Text = module.Name,
            Foreground = Res("Gold"),
            FontWeight = FontWeights.SemiBold,
            FontSize = 14
        });
        if (module.Version.Length > 0)
            titleRow.Children.Add(new TextBlock
            {
                Text = "  v" + module.Version,
                Foreground = Res("InkDim"),
                FontSize = 12,
                VerticalAlignment = VerticalAlignment.Center
            });
        if (_updates.TryGetValue(module.Id, out var update))
        {
            var updateButton = MakeButton("Update to " + update.Version);
            updateButton.Margin = new Thickness(10, 0, 0, 0);
            updateButton.Padding = new Thickness(9, 2, 9, 2);
            updateButton.FontSize = 11.5;
            updateButton.Foreground = Res("Gold");
            updateButton.BorderBrush = Res("Gold");
            updateButton.VerticalAlignment = VerticalAlignment.Center;
            updateButton.ToolTip = "Download and install version " + update.Version + ". Your settings are kept.";
            updateButton.Click += async (_, __) => await UpdateModuleAsync(module, update);
            titleRow.Children.Add(updateButton);

            var whatsNew = new TextBlock
            {
                Text = "What's new",
                Foreground = Res("InkDim"),
                FontSize = 11.5,
                Margin = new Thickness(10, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center,
                TextDecorations = TextDecorations.Underline,
                Cursor = System.Windows.Input.Cursors.Hand,
                ToolTip = "Opens this module's page on the website."
            };
            whatsNew.MouseLeftButtonUp += (_, __) => OpenModulePage(module.Id);
            titleRow.Children.Add(whatsNew);
        }
        header.Children.Add(titleRow);
        body.Children.Add(header);

        if (module.Author.Length > 0)
            body.Children.Add(new TextBlock
            {
                Text = "by " + module.Author,
                Foreground = Res("InkDim"),
                FontSize = 11,
                Margin = new Thickness(0, 2, 0, 0)
            });

        if (!module.Valid)
            body.Children.Add(new TextBlock
            {
                Text = module.Problem,
                Foreground = Hex("#E0A06A"),
                FontSize = 12,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 6, 0, 0)
            });
        else if (module.Description.Length > 0)
            body.Children.Add(new TextBlock
            {
                Text = module.Description,
                Foreground = Res("Ink"),
                FontSize = 12.5,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 6, 0, 0)
            });

        // Actions.
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 12, 0, 0) };
        if (module.Valid)
        {
            var toggle = MakeButton(module.Enabled ? "Disable" : "Enable");
            toggle.Click += (_, __) =>
            {
                try
                {
                    _modules.SetEnabled(module, !module.Enabled);
                    MarkChanged();
                    RenderList();
                }
                catch (Exception ex)
                {
                    Warn("Could not change this module:\n" + ex.Message);
                }
            };
            actions.Children.Add(toggle);

            if (ModuleSettingsFile.FilesOf(module.Directory).Count > 0)
            {
                var settings = MakeButton("Settings");
                settings.Margin = new Thickness(8, 0, 0, 0);
                settings.Click += (_, __) => OpenSettings(module);
                actions.Children.Add(settings);
            }
        }

        var remove = MakeButton("Remove");
        remove.Margin = new Thickness(8, 0, 0, 0);
        remove.Click += (_, __) => Remove(module);
        actions.Children.Add(remove);
        body.Children.Add(actions);

        return new Border
        {
            CornerRadius = new CornerRadius(8),
            Background = Hex("#B30F1B1D"),
            BorderBrush = Res("CardEdge"),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(14, 12, 14, 12),
            Margin = new Thickness(0, 0, 0, 10),
            Child = body
        };
    }

    private Border BuildChip(ModuleInfo module)
    {
        string text;
        Brush fg;
        if (!module.Valid)
        {
            text = "Invalid";
            fg = Hex("#E0A06A");
        }
        else if (module.Enabled)
        {
            text = "Enabled";
            fg = Hex("#7FC79B");
        }
        else
        {
            text = "Disabled";
            fg = Res("InkDim");
        }

        return new Border
        {
            CornerRadius = new CornerRadius(4),
            BorderBrush = fg,
            BorderThickness = new Thickness(1),
            Padding = new Thickness(8, 2, 8, 2),
            VerticalAlignment = VerticalAlignment.Center,
            Child = new TextBlock { Text = text, Foreground = fg, FontSize = 11 }
        };
    }

    private void Remove(ModuleInfo module)
    {
        var answer = MessageBox.Show(
            $"Remove the module \"{module.Name}\"?\n\nThis deletes its folder from game\\modules. It does not delete any database tables, so player progress a module stored is kept.",
            "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Warning);
        if (answer != MessageBoxResult.Yes)
            return;

        try
        {
            _modules.Remove(module);
            MarkChanged();
            RenderList();
        }
        catch (Exception ex)
        {
            Warn("Could not remove this module:\n" + ex.Message);
        }
    }

    // Opens the module's settings form. A save there can flip Enabled too, so the
    // list is read again afterwards.
    private void OpenSettings(ModuleInfo module)
    {
        var dlg = new ModuleSettingsWindow(module) { Owner = this };
        dlg.ShowDialog();
        if (dlg.Saved)
        {
            MarkChanged();
            RenderList();
        }
    }

    // Installs the published version. The server must be stopped: it keeps module files open
    // and only reads modules at start. The old folder is kept in launcher\module-backups.
    private async Task UpdateModuleAsync(ModuleInfo module, CatalogModule update)
    {
        if (_busy) return;
        if (ModuleUpdates.ServerRunning(_paths))
        {
            Warn("Stop the server first, then update the module.\n\nThe server keeps module files open while it runs.");
            return;
        }

        _busy = true;
        ModuleList.IsEnabled = false;
        CloseButton.IsEnabled = false;
        ShowNote($"Downloading {module.Name} {update.Version} ...");
        try
        {
            var progress = new Progress<double>(p => ShowNote($"Downloading {module.Name} {update.Version} ... {p:P0}"));
            await ModuleUpdates.InstallAsync(_paths, module, update, progress, _ => { });
            ShowNote($"{module.Name} is now version {update.Version}. Changes apply the next time you start the server.");
        }
        catch (Exception ex)
        {
            ShowNote("The update did not finish. Your installed version was not changed.");
            Warn($"Could not update {module.Name}:\n" + ex.Message);
        }
        finally
        {
            _busy = false;
            ModuleList.IsEnabled = true;
            CloseButton.IsEnabled = true;
            RenderList();
        }
    }

    private static void OpenModulePage(string id)
    {
        try
        {
            Process.Start(new ProcessStartInfo(ModuleUpdates.SiteModulesPage + "#" + Uri.EscapeDataString(id)) { UseShellExecute = true });
        }
        catch (Exception ex)
        {
            Warn("Could not open the website:\n" + ex.Message);
        }
    }

    private void ShowNote(string text)
    {
        RestartNote.Text = text;
        RestartNote.Visibility = Visibility.Visible;
    }

    private void MarkChanged() => ShowNote("Changes apply the next time you start the server.");

    private Button MakeButton(string text) => new()
    {
        Content = text,
        Style = (Style) FindResource("Btn")
    };

    private static void Warn(string message)
        => MessageBox.Show(message, "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Warning);

    private Brush Res(string key) => (Brush) FindResource(key);

    private static Brush Hex(string hex) => new SolidColorBrush((Color) ColorConverter.ConvertFromString(hex));
}
