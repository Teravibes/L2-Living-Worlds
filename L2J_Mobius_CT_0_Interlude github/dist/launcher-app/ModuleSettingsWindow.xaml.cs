using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using LivingWorld.Core;

namespace LivingWorld;

// Settings of one module, built from the .ini files in its config folder. Each
// "Key = Value" line becomes a row with the comment written above it as help text:
// True/False values are a tick box, everything else a text box. Saving rewrites only
// the changed values in place, so every comment and line of the file stays as it was.
// "Open config folder" is there for anything the form does not cover.
public partial class ModuleSettingsWindow : Window
{
    private const int HelpPreviewChars = 240;

    private readonly ModuleInfo _module;
    private readonly List<string> _files;
    private ModuleSettingsFile? _current;
    private readonly List<(FrameworkElement Row, ModuleSetting Setting)> _rows = new();
    private readonly List<FrameworkElement> _headings = new();

    // True once something was saved, so the Modules window can show its restart note.
    public bool Saved { get; private set; }

    public ModuleSettingsWindow(ModuleInfo module)
    {
        InitializeComponent();
        _module = module;
        _files = ModuleSettingsFile.FilesOf(module.Directory);
        TitleText.Text = "Settings: " + module.Name;

        TitleBar.MouseLeftButtonDown += (_, __) => { try { DragMove(); } catch { } };
        CancelButton.Click += (_, __) => Close();
        SaveButton.Click += (_, __) => Save();
        FolderButton.Click += (_, __) => OpenConfigFolder();
        SearchBox.TextChanged += (_, __) => ApplySearch();
        Closing += (_, e) => { if (!ConfirmDiscard()) e.Cancel = true; };

        BuildFileBar();
        if (_files.Count > 0)
            LoadFile(_files[0]);
        else
            ShowEmpty("This module has no settings file (config\\*.ini).");
    }

    private void BuildFileBar()
    {
        FileBar.Children.Clear();
        FileBar.Visibility = _files.Count > 1 ? Visibility.Visible : Visibility.Collapsed;
        foreach (var file in _files)
        {
            var button = new Button
            {
                Content = Path.GetFileName(file),
                Style = (Style) FindResource("Btn"),
                Margin = new Thickness(0, 0, 8, 0),
                Tag = file
            };
            button.Click += (_, __) =>
            {
                if (_current != null && string.Equals(_current.Path, file, StringComparison.OrdinalIgnoreCase))
                    return;
                if (ConfirmDiscard())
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

        foreach (Button b in FileBar.Children)
            b.BorderBrush = string.Equals((string) b.Tag, path, StringComparison.OrdinalIgnoreCase)
                ? Res("Gold")
                : Res("CardEdge");

        FileText.Text = "game\\modules\\" + Path.GetFileName(_module.Directory) + "\\config\\" + Path.GetFileName(path);
        BuildRows();
        ApplySearch();
        UpdateSaveState();
        Scroller.ScrollToTop();
    }

    private void ShowEmpty(string text)
    {
        SettingList.Children.Clear();
        _rows.Clear();
        _headings.Clear();
        EmptyText.Text = text;
        EmptyText.Visibility = Visibility.Visible;
        SaveButton.IsEnabled = false;
        FolderButton.IsEnabled = Directory.Exists(Path.Combine(_module.Directory, "config"));
    }

    private void BuildRows()
    {
        SettingList.Children.Clear();
        _rows.Clear();
        _headings.Clear();
        EmptyText.Visibility = Visibility.Collapsed;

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
                    Foreground = Res("Gold"),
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

    private FrameworkElement BuildRow(ModuleSetting setting)
    {
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(200) });

        var left = new StackPanel { Margin = new Thickness(0, 0, 14, 0) };
        left.Children.Add(new TextBlock
        {
            Text = setting.Key,
            Foreground = Res("Ink"),
            FontWeight = FontWeights.SemiBold,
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
            Foreground = Res("Bad"),
            FontSize = 11.5,
            Margin = new Thickness(0, 4, 0, 0),
            Visibility = Visibility.Collapsed
        };
        left.Children.Add(problem);
        Grid.SetColumn(left, 0);
        grid.Children.Add(left);

        FrameworkElement editor;
        if (setting.IsBool)
        {
            var box = new CheckBox
            {
                Content = "On",
                IsChecked = IsTrue(setting.Value),
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(0, 2, 0, 0)
            };
            box.Click += (_, __) =>
            {
                setting.Value = BoolText(box.IsChecked == true, setting.OriginalValue);
                UpdateSaveState();
            };
            editor = box;
        }
        else
        {
            var text = new TextBox { Text = setting.Value, VerticalAlignment = VerticalAlignment.Top };
            text.TextChanged += (_, __) =>
            {
                setting.Value = text.Text;
                var why = setting.Problem();
                problem.Text = why.Length > 0 ? "This setting " + why + "." : "";
                problem.Visibility = why.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
                text.BorderBrush = why.Length > 0 ? Res("Bad") : Res("CardEdge");
                UpdateSaveState();
            };
            editor = text;
        }
        Grid.SetColumn(editor, 1);
        grid.Children.Add(editor);

        return new Border
        {
            CornerRadius = new CornerRadius(8),
            Background = Hex("#B30F1B1D"),
            BorderBrush = Res("CardEdge"),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(14, 10, 14, 10),
            Margin = new Thickness(0, 0, 0, 8),
            Child = grid
        };
    }

    // Long help text starts folded so the list stays readable; "Show more" opens it.
    private FrameworkElement BuildHelp(string help)
    {
        var panel = new StackPanel();
        var text = new TextBlock
        {
            Foreground = Res("InkDim"),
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
            Foreground = Res("Gold"),
            FontSize = 11.5,
            Cursor = Cursors.Hand,
            Margin = new Thickness(0, 3, 0, 0)
        };
        var open = false;
        more.MouseLeftButtonUp += (_, __) =>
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
        var query = SearchBox.Text.Trim();
        SearchHint.Visibility = SearchBox.Text.Length == 0 ? Visibility.Visible : Visibility.Collapsed;
        bool searching = query.Length > 0;
        int shown = 0;
        foreach (var (row, setting) in _rows)
        {
            bool match = !searching
                || setting.Key.Contains(query, StringComparison.OrdinalIgnoreCase)
                || setting.Help.Contains(query, StringComparison.OrdinalIgnoreCase)
                || setting.InlineComment.Contains(query, StringComparison.OrdinalIgnoreCase);
            row.Visibility = match ? Visibility.Visible : Visibility.Collapsed;
            if (match) shown++;
        }
        foreach (var heading in _headings)
            heading.Visibility = searching ? Visibility.Collapsed : Visibility.Visible;

        if (_rows.Count > 0)
        {
            EmptyText.Text = "No setting matches \"" + query + "\".";
            EmptyText.Visibility = shown == 0 ? Visibility.Visible : Visibility.Collapsed;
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

    private bool Save()
    {
        if (_current == null || !_current.HasChanges)
            return true;
        if (_current.ChangedOnDisk)
        {
            var answer = MessageBox.Show(
                Path.GetFileName(_current.Path) + " was changed outside this window after it was opened (in a text editor or by the Enable switch).\n\nSave anyway? Yes overwrites those outside changes for the settings you changed here and keeps the rest of the file as it was when this window loaded it.",
                "Living World Launcher", MessageBoxButton.YesNo, MessageBoxImage.Warning);
            if (answer != MessageBoxResult.Yes)
                return false;
        }

        try
        {
            _current.Save();
        }
        catch (Exception ex)
        {
            MessageBox.Show("Could not save " + Path.GetFileName(_current.Path) + ":\n" + ex.Message,
                "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Warning);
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
    private bool ConfirmDiscard()
    {
        if (_current == null || !_current.HasChanges)
            return true;
        var answer = MessageBox.Show(
            "Save your changes to " + Path.GetFileName(_current.Path) + "?",
            "Living World Launcher", MessageBoxButton.YesNoCancel, MessageBoxImage.Question);
        if (answer == MessageBoxResult.Cancel)
            return false;
        if (answer == MessageBoxResult.Yes)
            return Save();
        return true;
    }

    // Opens the module's config folder in Windows Explorer, so the player can open the
    // .ini in any editor themselves. The launcher does not start notepad.exe with a file
    // argument: Avast flagged that as IDP.Generic on the unsigned launcher (2026-12-14).
    // Handing a folder to the shell opens it in the running Explorer instead.
    private void OpenConfigFolder()
    {
        var path = _current?.Path ?? _files.FirstOrDefault();
        var folder = path != null
            ? Path.GetDirectoryName(path)
            : Path.Combine(_module.Directory, "config");
        if (folder == null || !Directory.Exists(folder))
            return;
        try
        {
            Process.Start(new ProcessStartInfo(folder) { UseShellExecute = true, Verb = "open" });
            StatusText.Text = "Opened the config folder. If you edit a file there, reopen this window to see the changes here.";
        }
        catch (Exception ex)
        {
            MessageBox.Show("Could not open the folder:\n" + ex.Message,
                "Living World Launcher", MessageBoxButton.OK, MessageBoxImage.Warning);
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

    private Brush Res(string key) => (Brush) FindResource(key);

    private static Brush Hex(string hex) => new SolidColorBrush((Color) ColorConverter.ConvertFromString(hex));
}
