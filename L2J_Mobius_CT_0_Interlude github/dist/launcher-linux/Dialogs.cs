using System;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;

namespace LivingWorld;

public enum DialogIcon { Info, Question, Warning }
public enum DialogButtons { Ok, YesNo, YesNoCancel }
public enum DialogResult { Ok, Yes, No, Cancel }

// The message boxes of the Windows launcher (MessageBox.Show), in the launcher's own look.
// Avalonia has no built-in message box, so this is a small window with the same text and
// buttons. Yes/No boxes default to the safe answer when closed with Esc or the window button.
public static class Dialogs
{
    public const string Title = "Living World Launcher";

    public static Task<DialogResult> Show(Window? owner, string text, DialogIcon icon = DialogIcon.Info,
        DialogButtons buttons = DialogButtons.Ok, DialogResult defaultResult = DialogResult.No)
    {
        var window = Create(text, icon, buttons, defaultResult);
        if (owner != null && owner.IsVisible)
            return ShowOwned(window, owner, buttons, defaultResult);
        var done = new TaskCompletionSource<DialogResult>();
        window.Closed += (_, _) => done.TrySetResult(window.Tag is DialogResult r ? r : Fallback(buttons, defaultResult));
        window.Show();
        return done.Task;
    }

    private static async Task<DialogResult> ShowOwned(Window window, Window owner, DialogButtons buttons, DialogResult defaultResult)
    {
        await window.ShowDialog(owner);
        return window.Tag is DialogResult r ? r : Fallback(buttons, defaultResult);
    }

    public static async Task<bool> Ask(Window? owner, string text, DialogIcon icon = DialogIcon.Question,
        DialogResult defaultResult = DialogResult.No)
        => await Show(owner, text, icon, DialogButtons.YesNo, defaultResult) == DialogResult.Yes;

    public static Task Warn(Window? owner, string text) => Show(owner, text, DialogIcon.Warning);

    public static Task Info(Window? owner, string text) => Show(owner, text, DialogIcon.Info);

    private static DialogResult Fallback(DialogButtons buttons, DialogResult defaultResult) => buttons switch
    {
        DialogButtons.Ok => DialogResult.Ok,
        DialogButtons.YesNoCancel => DialogResult.Cancel,
        _ => DialogResult.No,
    };

    public static Window Create(string text, DialogIcon icon, DialogButtons buttons, DialogResult defaultResult = DialogResult.No)
    {
        var window = new Window
        {
            Title = Title,
            Width = 460,
            SizeToContent = SizeToContent.Height,
            CanResize = false,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            SystemDecorations = SystemDecorations.None,
            Background = Brushes.Transparent,
            TransparencyLevelHint = new[] { WindowTransparencyLevel.Transparent },
            ShowInTaskbar = false,
        };

        var mark = icon switch
        {
            DialogIcon.Warning => ("!", Res("Warn")),
            DialogIcon.Question => ("?", Res("Gold")),
            _ => ("i", Res("Ok")),
        };
        var badge = new Border
        {
            Width = 30, Height = 30, CornerRadius = new CornerRadius(15),
            BorderBrush = mark.Item2, BorderThickness = new Thickness(1.5),
            VerticalAlignment = VerticalAlignment.Top,
            Margin = new Thickness(0, 2, 14, 0),
            Child = new TextBlock
            {
                Text = mark.Item1, Foreground = mark.Item2, FontWeight = FontWeight.Bold, FontSize = 15,
                HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
            },
        };
        var message = new SelectableTextBlock
        {
            Text = text,
            TextWrapping = TextWrapping.Wrap,
            Foreground = Res("Ink"),
            FontSize = 13,
            LineHeight = 19,
        };
        var top = new DockPanel { Margin = new Thickness(22, 20, 22, 16) };
        DockPanel.SetDock(badge, Dock.Left);
        top.Children.Add(badge);
        top.Children.Add(message);

        var row = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Right,
            Spacing = 8,
            Margin = new Thickness(22, 0, 22, 18),
        };
        void Add(string label, DialogResult result, bool primary)
        {
            var b = new Button { Content = label, IsDefault = primary, IsCancel = false };
            b.Classes.Add("btn");
            if (primary) b.Classes.Add("primary");
            b.Click += (_, _) => { window.Tag = result; window.Close(); };
            row.Children.Add(b);
        }
        switch (buttons)
        {
            case DialogButtons.Ok:
                Add("OK", DialogResult.Ok, true);
                break;
            case DialogButtons.YesNo:
                Add("No", DialogResult.No, defaultResult == DialogResult.No);
                Add("Yes", DialogResult.Yes, defaultResult == DialogResult.Yes);
                break;
            case DialogButtons.YesNoCancel:
                Add("Cancel", DialogResult.Cancel, false);
                Add("No", DialogResult.No, false);
                Add("Yes", DialogResult.Yes, true);
                break;
        }

        // The same frame as the launcher's own dialogs: a title strip to drag, a hairline border.
        var titleBar = new Border
        {
            Height = 36,
            Background = Res("Bar"),
            BorderBrush = Res("Line"),
            BorderThickness = new Thickness(0, 0, 0, 1),
            Child = new TextBlock
            {
                Text = Title, Margin = new Thickness(18, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center,
                Foreground = Res("Gold"), FontSize = 12.5, FontWeight = FontWeight.SemiBold,
            },
        };
        titleBar.PointerPressed += (_, e) =>
        {
            if (e.GetCurrentPoint(window).Properties.IsLeftButtonPressed) window.BeginMoveDrag(e);
        };

        var panel = new StackPanel();
        panel.Children.Add(titleBar);
        panel.Children.Add(top);
        panel.Children.Add(row);
        window.Content = new Border
        {
            CornerRadius = new CornerRadius(10),
            ClipToBounds = true,
            Background = Res("Bg"),
            BorderBrush = Res("Line"),
            BorderThickness = new Thickness(1),
            Child = panel,
        };
        window.KeyDown += (_, e) =>
        {
            if (e.Key == Avalonia.Input.Key.Escape)
            {
                var r = Fallback(buttons, defaultResult);
                window.Tag = r;
                window.Close();
            }
        };
        return window;
    }

    public static IBrush Res(string key) =>
        Application.Current!.Styles.TryGetResource(key, null, out var v) && v is IBrush b ? b : Brushes.White;
}
