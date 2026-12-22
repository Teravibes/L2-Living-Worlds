using System;
using System.Collections.Generic;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using LivingWorld.Core;

namespace LivingWorld;

// The Installed Modules panel, as in launcher-app/ModulesWindow. It lists what is in game/modules,
// lets the player turn a module on or off (rewrites that module's config/module.ini, takes effect
// on the next server start), opens a module's settings, updates a module from the live catalog,
// and removes a module by deleting its one folder. It never drops database tables.
public partial class ModulesWindow : Window
{
    private readonly LauncherPaths _paths;
    private readonly Modules _modules;
    private List<CatalogModule>? _catalog;
    private Dictionary<string, CatalogModule> _updates = new(StringComparer.OrdinalIgnoreCase);
    private bool _busy;

    // The catalog this window used, so the launcher can keep one it fetched here.
    public List<CatalogModule>? Catalog => _catalog;

    public ModulesWindow() : this(LauncherPaths.Discover(), null) { }

    // catalog: the live module catalog the launcher already fetched, or null to fetch it here.
    public ModulesWindow(LauncherPaths paths, List<CatalogModule>? catalog)
    {
        InitializeComponent();
        _paths = paths;
        _modules = new Modules(paths);
        _catalog = catalog;

        TitleBar.PointerPressed += (_, e) => { if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) BeginMoveDrag(e); };
        CloseButton.Click += (_, _) => { if (!_busy) Close(); };
        Closing += (_, e) => { if (_busy) e.Cancel = true; };
        KeyDown += (_, e) => { if (e.Key == Key.Escape && !_busy) Close(); };

        RenderList();
        if (_catalog == null)
            Opened += async (_, _) => await FetchCatalogAsync();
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
        EmptyText.IsVisible = modules.Count == 0;
        if (modules.Count == 0)
            return;

        if (!_modules.HasCoreList)
        {
            foreach (var module in modules)
                ModuleList.Children.Add(BuildCard(module));
            return;
        }

        AddSection("User modules", "Modules you added to game/modules yourself.",
            modules.FindAll(m => !m.Core),
            "You have not added any modules. Drop a module folder into game/modules and it will appear here.",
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
            Foreground = Dialogs.Res("Gold"),
            FontWeight = FontWeight.SemiBold,
            FontSize = 14,
            Margin = new Thickness(2, first ? 4 : 14, 0, 0)
        });
        ModuleList.Children.Add(new TextBlock
        {
            Text = subtitle,
            Foreground = Dialogs.Res("InkDim"),
            FontSize = 11.5,
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(2, 2, 0, 8)
        });

        if (modules.Count == 0)
        {
            ModuleList.Children.Add(new TextBlock
            {
                Text = emptyText,
                Foreground = Dialogs.Res("InkDim"),
                FontSize = 12.5,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(2, 0, 0, 10)
            });
            return;
        }

        foreach (var module in modules)
            ModuleList.Children.Add(BuildCard(module));
    }

    private Control BuildCard(ModuleInfo module)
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
            Foreground = Dialogs.Res("Gold"),
            FontWeight = FontWeight.SemiBold,
            FontSize = 14
        });
        if (module.Version.Length > 0)
            titleRow.Children.Add(new TextBlock
            {
                Text = "  v" + module.Version,
                Foreground = Dialogs.Res("InkDim"),
                FontSize = 12,
                VerticalAlignment = VerticalAlignment.Center
            });
        if (_updates.TryGetValue(module.Id, out var update))
        {
            var updateButton = MakeButton("Update to " + update.Version);
            updateButton.Margin = new Thickness(10, 0, 0, 0);
            updateButton.Padding = new Thickness(9, 2, 9, 2);
            updateButton.MinWidth = 0;
            updateButton.FontSize = 11.5;
            updateButton.Foreground = Dialogs.Res("Gold");
            updateButton.BorderBrush = Dialogs.Res("Gold");
            updateButton.VerticalAlignment = VerticalAlignment.Center;
            ToolTip.SetTip(updateButton, "Download and install version " + update.Version + ". Your settings are kept.");
            updateButton.Click += async (_, _) => await UpdateModuleAsync(module, update);
            titleRow.Children.Add(updateButton);

            var whatsNew = new TextBlock
            {
                Text = "What's new",
                Foreground = Dialogs.Res("InkDim"),
                FontSize = 11.5,
                Margin = new Thickness(10, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center,
                TextDecorations = TextDecorations.Underline,
                Cursor = new Cursor(StandardCursorType.Hand),
            };
            ToolTip.SetTip(whatsNew, "Opens this module's page on the website.");
            whatsNew.PointerReleased += (_, _) => OpenModulePage(module.Id);
            titleRow.Children.Add(whatsNew);
        }
        header.Children.Add(titleRow);
        body.Children.Add(header);

        if (module.Author.Length > 0)
            body.Children.Add(new TextBlock
            {
                Text = "by " + module.Author,
                Foreground = Dialogs.Res("InkDim"),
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
                Foreground = Dialogs.Res("Ink"),
                FontSize = 12.5,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 6, 0, 0)
            });

        // Actions.
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 12, 0, 0) };
        if (module.Valid)
        {
            var toggle = MakeButton(module.Enabled ? "Disable" : "Enable");
            toggle.Click += async (_, _) =>
            {
                try
                {
                    _modules.SetEnabled(module, !module.Enabled);
                    MarkChanged();
                    RenderList();
                }
                catch (Exception ex)
                {
                    await Dialogs.Warn(this, "Could not change this module:\n" + ex.Message);
                }
            };
            actions.Children.Add(toggle);

            if (ModuleSettingsFile.FilesOf(module.Directory).Count > 0)
            {
                var settings = MakeButton("Settings");
                settings.Margin = new Thickness(8, 0, 0, 0);
                settings.Click += async (_, _) => await OpenSettings(module);
                actions.Children.Add(settings);
            }
        }

        var remove = MakeButton("Remove");
        remove.Margin = new Thickness(8, 0, 0, 0);
        remove.Click += async (_, _) => await Remove(module);
        actions.Children.Add(remove);
        body.Children.Add(actions);

        return new Border
        {
            CornerRadius = new CornerRadius(8),
            Background = Hex("#B30F1B1D"),
            BorderBrush = Dialogs.Res("CardEdge"),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(14, 12, 14, 12),
            Margin = new Thickness(0, 0, 0, 10),
            Child = body
        };
    }

    private static Border BuildChip(ModuleInfo module)
    {
        string text;
        IBrush fg;
        if (!module.Valid) { text = "Invalid"; fg = Hex("#E0A06A"); }
        else if (module.Enabled) { text = "Enabled"; fg = Hex("#7FC79B"); }
        else { text = "Disabled"; fg = Dialogs.Res("InkDim"); }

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

    private async Task Remove(ModuleInfo module)
    {
        if (!await Dialogs.Ask(this,
                $"Remove the module \"{module.Name}\"?\n\nThis deletes its folder from game/modules. It does not delete any database tables, so player progress a module stored is kept.",
                DialogIcon.Warning))
            return;

        try
        {
            _modules.Remove(module);
            MarkChanged();
            RenderList();
        }
        catch (Exception ex)
        {
            await Dialogs.Warn(this, "Could not remove this module:\n" + ex.Message);
        }
    }

    // Opens the module's settings form. A save there can flip Enabled too, so the list is read again.
    private async Task OpenSettings(ModuleInfo module)
    {
        var dlg = new ModuleSettingsWindow(module);
        await dlg.ShowDialog(this);
        if (dlg.Saved)
        {
            MarkChanged();
            RenderList();
        }
    }

    // Installs the published version. The server must be stopped: it keeps module files open and
    // only reads modules at start. The old folder is kept in launcher/module-backups.
    private async Task UpdateModuleAsync(ModuleInfo module, CatalogModule update)
    {
        if (_busy) return;
        if (ModuleUpdates.ServerRunning(_paths))
        {
            await Dialogs.Warn(this, "Stop the server first, then update the module.\n\nThe server keeps module files open while it runs.");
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
            await Dialogs.Warn(this, $"Could not update {module.Name}:\n" + ex.Message);
        }
        finally
        {
            _busy = false;
            ModuleList.IsEnabled = true;
            CloseButton.IsEnabled = true;
            RenderList();
        }
    }

    private async void OpenModulePage(string id)
    {
        try { Platform.Open(ModuleUpdates.SiteModulesPage + "#" + Uri.EscapeDataString(id)); }
        catch (Exception ex) { await Dialogs.Warn(this, "Could not open the website:\n" + ex.Message); }
    }

    private void ShowNote(string text)
    {
        RestartNote.Text = text;
        RestartNote.IsVisible = true;
    }

    private void MarkChanged() => ShowNote("Changes apply the next time you start the server.");

    private static Button MakeButton(string text)
    {
        var b = new Button { Content = text };
        b.Classes.Add("btn");
        return b;
    }

    private static IBrush Hex(string hex) => new SolidColorBrush(Color.Parse(hex));
}
