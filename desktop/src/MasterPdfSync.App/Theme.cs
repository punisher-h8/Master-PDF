namespace MasterPdfSync.App;

/// <summary>The window's colours, fonts and plain controls.</summary>
internal static class Theme
{
    public static readonly Color Background = Color.FromArgb(0x0F, 0x0E, 0x0C);
    public static readonly Color Surface = Color.FromArgb(0x21, 0x1E, 0x19);
    public static readonly Color Raised = Color.FromArgb(0x33, 0x2E, 0x25);
    public static readonly Color Line = Color.FromArgb(0x4A, 0x43, 0x37);
    public static readonly Color Gold = Color.FromArgb(0xEE, 0xC1, 0x67);
    public static readonly Color Ink = Color.FromArgb(0xF4, 0xF0, 0xE8);
    public static readonly Color Muted = Color.FromArgb(0xB5, 0xAE, 0xA3);
    public static readonly Color Faint = Color.FromArgb(0x82, 0x7B, 0x70);

    /// <summary>
    /// 1 except in tests, which show with 2 what a screen at 200 % shows. There the fonts grow with the screen.
    /// </summary>
    public static float Scale { get; set; } = 1;

    public static Font Font(float size, bool strong = false) =>
        new(strong ? "Segoe UI Semibold" : "Segoe UI", size * Scale);

    public static TableLayoutPanel Column(int columns = 1, int wide = 0)
    {
        var panel = new TableLayoutPanel
        {
            Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink,
            ColumnCount = columns, Margin = Padding.Empty,
        };
        for (var i = 0; i < columns; i++)
            panel.ColumnStyles.Add(i == wide ? new ColumnStyle(SizeType.Percent, 100) : new ColumnStyle(SizeType.AutoSize));
        return panel;
    }

    // Anchored to both sides of its cell, an auto-sized label wraps instead of being clipped.
    public static Label Caption(Color color, string text = "", ContentAlignment align = ContentAlignment.TopLeft) => new()
    {
        Text = text, AutoSize = true, Anchor = AnchorStyles.Left | AnchorStyles.Right, ForeColor = color,
        UseMnemonic = false, // Device names and error texts may contain "&".
        TextAlign = align, Margin = new Padding(0, 3, 0, 3),
    };

    public static Label Heading(string text)
    {
        var label = Caption(Gold, text);
        label.Font = Font(10.5F, strong: true);
        label.Margin = new Padding(0, 8, 0, 4);
        return label;
    }

    public static Label Banner(Color color, Color background)
    {
        var label = Caption(color);
        label.BackColor = background;
        label.Padding = new Padding(10, 8, 10, 8);
        label.Visible = false;
        return label;
    }

    public static Button Button(string text) => new FlatButton
    {
        Text = text, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Anchor = AnchorStyles.None,
        Padding = new Padding(8, 2, 8, 2), Margin = new Padding(3), UseMnemonic = false,
    };

    /// <summary>
    /// Fits the margins of controls made later on to the screen. Those made with the window are scaled with it.
    /// </summary>
    public static T Scaled<T>(T control) where T : Control
    {
        var factor = Scale * control.DeviceDpi / 96;
        control.Scale(new SizeF(factor, factor));
        return control;
    }

    /// <summary>Changes the text only if it is another one, and hides the control if there is none.</summary>
    public static void Fill(Control control, string? text)
    {
        if (control.Text != (text ?? "")) control.Text = text ?? "";
        control.Visible = text is not null;
    }
}
