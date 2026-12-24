using MasterPdfSync.Core;
using QRCoder;

namespace MasterPdfSync.App;

/// <summary>The window: pairing QR code, status and linked phones. It only shows what it is given.</summary>
internal sealed class MainForm : Form
{
    private const int LogicalWidth = 440;

    private static readonly Color Background = Color.FromArgb(0x0F, 0x0E, 0x0C);
    private static readonly Color Surface = Color.FromArgb(0x21, 0x1E, 0x19);
    private static readonly Color Gold = Color.FromArgb(0xEE, 0xC1, 0x67);
    private static readonly Color Ink = Color.FromArgb(0xF4, 0xF0, 0xE8);
    private static readonly Color Muted = Color.FromArgb(0xB5, 0xAE, 0xA3);

    private readonly TableLayoutPanel _content = Column();
    private readonly Label _notice = Caption(Ink, Color.FromArgb(0x6B, 0x48, 0x06));
    private readonly Label _error = Caption(Color.FromArgb(0xFF, 0xDA, 0xD4), Color.FromArgb(0x8C, 0x25, 0x17));
    private readonly Label _scanHint = Caption(Ink);
    private readonly PictureBox _qr = new()
    {
        Size = new Size(280, 280), SizeMode = PictureBoxSizeMode.Zoom, Anchor = AnchorStyles.None,
        BackColor = Color.White, Margin = new Padding(0, 8, 0, 8), Visible = false,
    };
    private readonly Label _placeholder = Caption(Muted);
    private readonly Label _expiry = Caption(Muted);
    private readonly Button _newCode = Flat(UiText.NewCode);
    private readonly Label _status = Caption(Gold);
    private readonly Label _firewall = Caption(Muted);
    private readonly TableLayoutPanel _devices = Column(2);
    private readonly CheckBox _autostart = new()
    {
        Text = UiText.Autostart, AutoSize = true, Anchor = AnchorStyles.None, ForeColor = Ink,
        Margin = new Padding(0, 16, 0, 8),
    };

    private string? _payload;
    private string? _shownDevices;

    public MainForm()
    {
        SuspendLayout();
        AutoScaleDimensions = new SizeF(96F, 96F);
        AutoScaleMode = AutoScaleMode.Dpi;
        Text = UiText.AppName;
        Font = new Font("Segoe UI", 10F);
        BackColor = Background;
        ForeColor = Ink;
        if (UiText.Arabic)
        {
            RightToLeft = RightToLeft.Yes;
            RightToLeftLayout = true;
        }
        ClientSize = new Size(LogicalWidth, 750);
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        Icon = AppIcon(SystemInformation.IconSize);

        var title = Caption(Gold);
        title.Text = UiText.AppName;
        title.Font = new Font("Segoe UI Semibold", 16F);
        var devicesTitle = Caption(Gold);
        devicesTitle.Text = UiText.Devices;
        devicesTitle.Margin = new Padding(0, 16, 0, 4);
        var openFolder = Flat(UiText.OpenFolder);
        _scanHint.Text = UiText.ScanHint;
        _firewall.Text = UiText.FirewallHint;
        _notice.Visible = _error.Visible = _expiry.Visible = false;

        _content.Padding = new Padding(20, 12, 20, 16);
        _content.BackColor = Background;
        _content.Controls.AddRange([title, _notice, _error, _scanHint, _qr, _placeholder, _expiry, _newCode,
            _status, _firewall, devicesTitle, _devices, _autostart, openFolder]);
        var scroller = new Panel { Dock = DockStyle.Fill, AutoScroll = true };
        scroller.Controls.Add(_content);
        Controls.Add(scroller);

        _newCode.Click += (_, _) => NewCodeRequested?.Invoke();
        openFolder.Click += (_, _) => OpenFolderRequested?.Invoke();
        _autostart.Click += (_, _) => AutostartChanged?.Invoke(_autostart.Checked);
        ResumeLayout(false);
        PerformLayout();
    }

    public event Action? NewCodeRequested;
    public event Action? OpenFolderRequested;
    public event Action<bool>? AutostartChanged;
    public event Action<string>? UnlinkRequested;

    /// <summary>Everything in the window, including what needs scrolling to.</summary>
    internal Control Content => _content;

    public static Icon AppIcon(Size size)
    {
        using var stream = typeof(MainForm).Assembly.GetManifestResourceStream("app.ico")!;
        return new Icon(stream, size);
    }

    public void ShowNotice(string text) => Fill(_notice, text);

    public void ShowError(string? text) => Fill(_error, text);

    public void ShowAutostart(bool enabled, bool changeable)
    {
        _autostart.Checked = enabled;
        _autostart.Enabled = changeable;
    }

    public void ShowQr(string payload, DateTimeOffset expiresAt)
    {
        if (payload != _payload)
        {
            var old = _qr.Image;
            _qr.Image = QrImage(payload);
            old?.Dispose();
            _payload = payload;
        }
        _qr.Visible = _scanHint.Visible = _newCode.Visible = true;
        _placeholder.Visible = false;
        Fill(_expiry, string.Format(UiText.CodeExpires, UiText.Time(expiresAt)));
    }

    /// <summary>Says why there is no QR code to scan.</summary>
    public void ShowNoQr(string reason)
    {
        _qr.Visible = _scanHint.Visible = _newCode.Visible = _expiry.Visible = false;
        Fill(_placeholder, reason);
    }

    public void ShowDevices(IReadOnlyList<PairedDevice> devices)
    {
        var last = devices.Where(d => d.LastSeen is not null).MaxBy(d => d.LastSeen);
        _status.Text = last is null
            ? UiText.Waiting
            : string.Format(UiText.LastSync, UiText.DateAndTime(last.LastSeen!.Value), last.Name);
        _firewall.Visible = devices.Count == 0;

        // Rebuilt only when the list changes, as every request from a phone ends up here.
        var key = string.Join('\n', devices.Select(d => d.DeviceId + d.Name));
        if (key == _shownDevices) return;
        _shownDevices = key;

        _devices.SuspendLayout();
        foreach (var old in _devices.Controls.Cast<Control>().ToArray()) old.Dispose();
        _devices.RowCount = 0;
        if (devices.Count == 0)
        {
            var none = Caption(Muted);
            none.Text = UiText.NoDevices;
            _devices.Controls.Add(none);
            _devices.SetColumnSpan(none, 2);
        }
        foreach (var device in devices)
        {
            var name = Caption(Ink);
            name.Text = device.Name;
            name.TextAlign = ContentAlignment.MiddleLeft;
            var unlink = Flat(UiText.Unlink);
            unlink.Click += (_, _) => UnlinkRequested?.Invoke(device.DeviceId);
            _devices.Controls.Add(name);
            _devices.Controls.Add(unlink);
        }
        _devices.ResumeLayout(true);
    }

    protected override void OnLoad(EventArgs e)
    {
        base.OnLoad(e);
        // A small or highly scaled screen gets a shorter window that scrolls.
        var room = Screen.FromControl(this).WorkingArea.Height - (Height - ClientSize.Height);
        ClientSize = new Size(ClientSize.Width, Math.Min(ClientSize.Height, room));
        CenterToScreen();
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) _qr.Image?.Dispose();
        base.Dispose(disposing);
    }

    private static void Fill(Label label, string? text)
    {
        label.Text = text ?? "";
        label.Visible = text is not null;
    }

    private static Bitmap QrImage(string payload)
    {
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(payload, QRCodeGenerator.ECCLevel.M, forceUtf8: true);
        using var stream = new MemoryStream(new PngByteQRCode(data).GetGraphic(10));
        using var image = Image.FromStream(stream);
        return new Bitmap(image); // A copy that does not need the stream any more.
    }

    private static TableLayoutPanel Column(int columns = 1)
    {
        var panel = new TableLayoutPanel
        {
            Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink,
            ColumnCount = columns, Margin = Padding.Empty,
        };
        panel.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        for (var i = 1; i < columns; i++) panel.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        return panel;
    }

    // Anchored to both sides of its cell, an auto-sized label wraps instead of being clipped.
    private static Label Caption(Color color, Color? background = null)
    {
        var label = new Label
        {
            AutoSize = true, Anchor = AnchorStyles.Left | AnchorStyles.Right, ForeColor = color,
            UseMnemonic = false, // Device names and error texts may contain "&".
            TextAlign = ContentAlignment.TopCenter, Margin = new Padding(0, 4, 0, 4),
        };
        if (background is { } back)
        {
            label.BackColor = back;
            label.Padding = new Padding(8);
        }
        return label;
    }

    private static Button Flat(string text)
    {
        var button = new Button
        {
            Text = text, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Anchor = AnchorStyles.None,
            FlatStyle = FlatStyle.Flat, BackColor = Surface, ForeColor = Gold, Padding = new Padding(14, 3, 14, 3),
            Margin = new Padding(4),
        };
        button.FlatAppearance.BorderColor = Gold;
        return button;
    }
}
