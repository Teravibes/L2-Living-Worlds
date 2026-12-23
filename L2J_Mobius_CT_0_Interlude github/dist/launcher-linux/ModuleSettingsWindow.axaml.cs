using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using LivingWorld.Core;

namespace LivingWorld;

// Settings of one module, built from the .ini files in its config folder, as in
// launcher-app/ModuleSettingsWindow. Each "Key = Value" line becomes a row with the comment
// written above it as help text: True/False values are a tick box, everything else a text box.
// Saving rewrites only the changed values in place (ModuleSettingsFile in Core).
public partial class ModuleSettingsWindow : Window
{
    private const int HelpPreviewChars = 240;

    private readonly ModuleInfo _module;
    private readonly List<string> _files;
    private ModuleSettingsFile? _current;
    private readonly List<(Control Row, ModuleSetting Setting)> _rows = new();
    private readonly List<Control> _headings = new();
    private bool _closeConfirmed;

    // True once something was saved, so the Modules window can show its restart note.
    public bool Saved { get; private set; }

    public ModuleSettingsWindow()
    {
        InitializeComponent();
        _module = null!;
        _files = new List<string>();
    }

    public ModuleSettingsWindow(ModuleInfo module)
    {
        InitializeComponent();
        _module = module;
        _files = ModuleSettingsFile.FilesOf(module.Directory);
        TitleText.Text = "Settings: " + module.Name;

        TitleBar.PointerPressed += (_, e) => { if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) BeginMoveDrag(e); };
        CancelButton.Click += (_, _) => Close();
        SaveButton.Click += async (_, _) => await Save();
        FolderButton.Click += async (_, _) => await OpenConfigFolder();
        SearchBox.TextChanged += (_, _) => ApplySearch();
        KeyDown += (_, e) => { if (e.Key == Key.Escape) Close(); };
        Closing += async (_, e) =>
        {
            if (_closeConfirmed || _current == null || !_current.HasChanges) return;
            e.Cancel = true;
            if (await ConfirmDiscard())
            {
                _closeConfirmed = true;
                Close();
            }
        };

        BuildFileBar();
        if (_files.Count > 0)
            LoadFile(_files[0]);
        else
            ShowEmpty("This module has no settings file (config/*.ini).");
    }

    private void BuildFileBar()
    {
        FileBar.Children.Clear();
        FileBar.IsVisible = _files.Count > 1;
        foreach (var file in _files)
        {
            var button = new Button { Content = Path.GetFileName(file), Margin = new Thickness(0, 0, 8, 0), Tag = file };
            button.Classes.Add("btn");
            button.Click += async (_, _) =>
            {
                if (_current != null && string.Equals(_current.Path, file, StringComparison.OrdinalIgnoreCase))
                    return;
                if (await ConfirmDiscard())
                    LoadFile(file);
            };
            FileBar.Children.Add(button);
        }
    }

    private void LoadFile(string path)
    {
        try
        {
            _current = ModuleSettingsFile.Load(path);
        }
        catch (Exception ex)
        {
            _current = null;
            ShowEmpty("Could not read " + Path.GetFileName(path) + ":\n" + ex.Message);
            return;
        }

        foreach (var b in FileBar.Children.OfType<Button>())
            b.BorderBrush = string.Equals((string?)b.Tag, path, StringComparison.OrdinalIgnoreCase)
                ? Dialogs.Res("Gold")
                : Dialogs.Res("CardEdge");

        FileText.Text = Path.Combine("game", "modules", Path.GetFileName(_module.Directory), "config", Path.GetFileName(path));
        BuildRows();
        ApplySearch();
        UpdateSaveState();
        Scroller.Offset = new Vector(0, 0);
    }

    private void ShowEmpty(string text)
    {
        SettingList.Children.Clear();
        _rows.Clear();
        _headings.Clear();
        EmptyText.Text = text;
        EmptyText.IsVisible = true;
        SaveButton.IsEnabled = false;
        FolderButton.IsEnabled = Directory.Exists(Path.Combine(_module.Directory, "config"));
    }

    private void BuildRows()
    {
        SettingList.Children.Clear();
        _rows.Clear();
        _headings.Clear();
        EmptyText.IsVisible = false;

        if (_current == null || _current.Settings.Count == 0)
        {
            ShowEmpty("This file has no settings.");
            return;
        }

        foreach (var setting in _current.Settings)
        {
            if (setting.Heading.Length > 0)
            {
                var heading = new TextBlock
                {
                    Text = setting.Heading,
                    Foreground = Dialogs.Res("Gold"),
                    FontSize = 12.5,
                    TextWrapping = TextWrapping.Wrap,
                    Margin = new Thickness(2, 12, 0, 8)
                };
                _headings.Add(heading);
                SettingList.Children.Add(heading);
            }

            var row = BuildRow(setting);
            _rows.Add((row, setting));
            SettingList.Children.Add(row);
        }
    }

    private Control BuildRow(ModuleSetting setting)
    {
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,200") };

        var left = new StackPanel { Margin = new Thickness(0, 0, 14, 0) };
        left.Children.Add(new TextBlock
        {
            Text = setting.Key,
            Foreground = Dialogs.Res("Ink"),
            FontWeight = FontWeight.SemiBold,
            FontSize = 13,
            TextWrapping = TextWrapping.Wrap
        });

        var help = setting.Help;
        if (setting.InlineComment.Length > 0)
            help = help.Length > 0 ? help + "\n\n" + setting.InlineComment : setting.InlineComment;
        if (help.Length > 0)
            left.Children.Add(BuildHelp(help));

        var problem = new TextBlock
        {
            Foreground = Dialogs.Res("Bad"),
            FontSize = 11.5,
            Margin = new Thickness(0, 4, 0, 0),
            IsVisible = false
        };
        left.Children.Add(problem);
        Grid.SetColumn(left, 0);
        grid.Children.Add(left);

        Control editor;
        if (setting.IsBool)
        {
            var box = new CheckBox
            {
                Content = "On",
                IsChecked = IsTrue(setting.Value),
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(0, 0, 0, 0)
            };
            box.IsCheckedChanged += (_, _) =>
            {
                setting.Value = BoolText(box.IsChecked == true, setting.OriginalValue);
                UpdateSaveState();
            };
            editor = box;
        }
        else
        {
            var text = new TextBox { Text = setting.Value, VerticalAlignment = VerticalAlignment.Top };
            text.TextChanged += (_, _) =>
            {
                setting.Value = text.Text ?? "";
                var why = setting.Problem();
                problem.Text = why.Length > 0 ? "This setting " + why + "." : "";
                problem.IsVisible = why.Length > 0;
                text.BorderBrush = why.Length > 0 ? Dialogs.Res("Bad") : Dialogs.Res("CardEdge");
                UpdateSaveState();
            };
            editor = text;
        }
        Grid.SetColumn(editor, 1);
        grid.Children.Add(editor);

        return new Border
        {
            CornerRadius = new CornerRadius(8),
            Background = new SolidColorBrush(Color.Parse("#B30F1B1D")),
            BorderBrush = Dialogs.Res("CardEdge"),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(14, 10, 14, 10),
            Margin = new Thickness(0, 0, 0, 8),
            Child = grid
        };
    }

    // Long help text starts folded so the list stays readable; "Show more" opens it.
    private static Control BuildHelp(string help)
    {
        var panel = new StackPanel();
        var text = new TextBlock
        {
            Foreground = Dialogs.Res("InkDim"),
            FontSize = 12,
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 3, 0, 0)
        };
        panel.Children.Add(text);

        if (help.Length <= HelpPreviewChars)
        {
            text.Text = help;
            return panel;
        }

        var cut = help.LastIndexOf(' ', HelpPreviewChars);
        var preview = help[..(cut > 80 ? cut : HelpPreviewChars)].TrimEnd() + " ...";
        text.Text = preview;
        var more = new TextBlock
        {
            Text = "Show more",
            Foreground = Dialogs.Res("Gold"),
            FontSize = 11.5,
            Cursor = new Cursor(StandardCursorType.Hand),
            Margin = new Thickness(0, 3, 0, 0)
        };
        var open = false;
        more.PointerReleased += (_, _) =>
        {
            open = !open;
            text.Text = open ? help : preview;
            more.Text = open ? "Show less" : "Show more";
        };
        panel.Children.Add(more);
        return panel;
    }

    private void ApplySearch()
    {
        var query = (SearchBox.Text ?? "").Trim();
        bool searching = query.Length > 0;
        int shown = 0;
        foreach (var (row, setting) in _rows)
        {
            bool match = !searching
                || setting.Key.Contains(query, StringComparison.OrdinalIgnoreCase)
                || setting.Help.Contains(query, StringComparison.OrdinalIgnoreCase)
                || setting.InlineComment.Contains(query, StringComparison.OrdinalIgnoreCase);
            row.IsVisible = match;
            if (match) shown++;
        }
        foreach (var heading in _headings)
            heading.IsVisible = !searching;

        if (_rows.Count > 0)
        {
            EmptyText.Text = "No setting matches \"" + query + "\".";
            EmptyText.IsVisible = shown == 0;
        }
    }

    private void UpdateSaveState()
    {
        if (_current == null)
        {
            SaveButton.IsEnabled = false;
            return;
        }
        int changed = _current.Settings.Count(s => s.Changed);
        bool bad = _current.Settings.Any(s => s.Changed && s.Problem().Length > 0);
        SaveButton.IsEnabled = changed > 0 && !bad;
        StatusText.Text = bad
            ? "Fix the marked setting before saving."
            : changed > 0
                ? changed + (changed == 1 ? " unsaved change." : " unsaved changes.")
                : Saved
                    ? "Saved. Changes apply the next time you start the server."
                    : "Changes apply the next time you start the server.";
    }

    private async Task<bool> Save()
    {
        if (_current == null || !_current.HasChanges)
            return true;
        if (_current.ChangedOnDisk)
        {
            if (!await Dialogs.Ask(this,
                    Path.GetFileName(_current.Path) + " was changed outside this window after it was opened (in a text editor or by the Enable switch).\n\nSave anyway? Yes overwrites those outside changes for the settings you changed here and keeps the rest of the file as it was when this window loaded it.",
                    DialogIcon.Warning))
                return false;
        }

        try
        {
            _current.Save();
        }
        catch (Exception ex)
        {
            await Dialogs.Warn(this, "Could not save " + Path.GetFileName(_current.Path) + ":\n" + ex.Message);
            return false;
        }

        Saved = true;
        var path = _current.Path;
        var query = SearchBox.Text;
        LoadFile(path);
        SearchBox.Text = query;
        return true;
    }

    // Asks before throwing away unsaved changes. True when it is fine to go on.
    private async Task<bool> ConfirmDiscard()
    {
        if (_current == null || !_current.HasChanges)
            return true;
        var answer = await Dialogs.Show(this,
            "Save your changes to " + Path.GetFileName(_current.Path) + "?",
            DialogIcon.Question, DialogButtons.YesNoCancel);
        if (answer == DialogResult.Cancel)
            return false;
        if (answer == DialogResult.Yes)
            return await Save();
        return true;
    }

    // Opens the module's config folder in the file manager, so the player can open the .ini in
    // any editor themselves.
    private async Task OpenConfigFolder()
    {
        var path = _current?.Path ?? _files.FirstOrDefault();
        var folder = path != null
            ? Path.GetDirectoryName(path)
            : Path.Combine(_module.Directory, "config");
        if (folder == null || !Directory.Exists(folder))
            return;
        try
        {
            Platform.Open(folder);
            StatusText.Text = "Opened the config folder. If you edit a file there, reopen this window to see the changes here.";
        }
        catch (Exception ex)
        {
            await Dialogs.Warn(this, "Could not open the folder:\n" + ex.Message);
        }
    }

    private static bool IsTrue(string value) => value.Trim().Equals("true", StringComparison.OrdinalIgnoreCase);

    // Writes True/False in the same letter case the file used, so "true" stays lower case.
    private static string BoolText(bool on, string original)
    {
        var word = on ? "True" : "False";
        var o = original.Trim();
        if (o.Length > 0 && o == o.ToLowerInvariant()) return word.ToLowerInvariant();
        if (o.Length > 1 && o == o.ToUpperInvariant()) return word.ToUpperInvariant();
        return word;
    }
}
