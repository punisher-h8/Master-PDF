using MasterPdfSync.Core;

namespace MasterPdfSync.App;

/// <summary>The window. It only shows the model it is given and passes on what the user asks for.</summary>
internal sealed class MainForm : Form
{
    public static readonly Size StandardSize = new(540, 810);
    private static readonly Size SmallestSize = new(420, 420);

    private readonly TableLayoutPanel _content = Theme.Column();
    private readonly Panel _scroller = new() { Dock = DockStyle.Fill, AutoScroll = true };
    private readonly Label _status = Theme.Caption(Theme.Muted);
    private readonly Label _error = Theme.Banner(Color.FromArgb(0xFF, 0xDA, 0xD4), Color.FromArgb(0x8C, 0x25, 0x17));
    private readonly Button _useAnyway = Theme.Button(UiText.UseAnyway);
    private readonly Label _useAnywayNote = Theme.Caption(Theme.Muted);
    private readonly Label _notice = Theme.Banner(Theme.Ink, Color.FromArgb(0x6B, 0x48, 0x06));
    private readonly Label _addressNotice = Theme.Banner(Theme.Ink, Color.FromArgb(0x6B, 0x48, 0x06));
    private readonly Label _recentTitle = Theme.Heading(UiText.Recent);
    private readonly TableLayoutPanel _body = Theme.Column();
    private readonly QrPanel _qr = new();
    private readonly RecentList _recent = new();
    private readonly Label _noRecent = Theme.Caption(Theme.Muted, UiText.NoRecent, ContentAlignment.MiddleCenter);
    private readonly DropStrip _drop = new();
    private readonly PhonesPanel _phones = new();
    private readonly TableLayoutPanel _phonesTitle = Theme.Column(2);
    private readonly Button _link = Theme.Button(UiText.LinkAnother);
    private readonly Label _folder = Theme.Caption(Theme.Ink, align: ContentAlignment.MiddleLeft);
    private readonly Button _changeFolder = Theme.Button(UiText.ChangeFolder);
    private readonly Label _addressTitle = Theme.Caption(Theme.Muted, UiText.Address);
    private readonly AddressPanel _addresses = new();
    private readonly CheckBox _autostart = new()
    {
        Text = UiText.Autostart, AutoSize = true, Anchor = AnchorStyles.Left, ForeColor = Theme.Ink,
        Margin = new Padding(0, 8, 0, 0),
    };

    private WindowModel _model = new();
    private bool _linking;
    private Size _savedSize;

    /// <param name="size">The size at 100 %, null for the standard one.</param>
    public MainForm(Size? size = null)
    {
        SuspendLayout();
        AutoScaleDimensions = new SizeF(96F / Theme.Scale, 96F / Theme.Scale);
        AutoScaleMode = AutoScaleMode.Dpi;
        Text = UiText.AppName;
        Font = Theme.Font(10F);
        BackColor = Theme.Background;
        ForeColor = Theme.Ink;
        if (UiText.Arabic)
        {
            RightToLeft = RightToLeft.Yes;
            RightToLeftLayout = true;
        }
        _savedSize = size ?? StandardSize;
        ClientSize = new Size(Math.Max(_savedSize.Width, SmallestSize.Width), Math.Max(_savedSize.Height, SmallestSize.Height));
        MinimumSize = SmallestSize;
        StartPosition = FormStartPosition.CenterScreen;
        Icon = AppIcon(SystemInformation.IconSize);
        AllowDrop = true;

        Compose();
        _scroller.Controls.Add(_content);
        Controls.Add(_scroller);
        // The list takes the room that is left. If there is too little, everything scrolls.
        _scroller.Layout += (_, _) => _content.MinimumSize = new Size(0, _scroller.ClientSize.Height);

        _qr.NewCodeRequested += () => NewCodeRequested?.Invoke();
        _recent.OpenRequested += item => OpenRequested?.Invoke(item);
        _recent.ShowRequested += item => ShowInFolderRequested?.Invoke(item);
        _drop.AddRequested += () => AddRequested?.Invoke();
        _phones.UnlinkRequested += id => UnlinkRequested?.Invoke(id);
        _changeFolder.Click += (_, _) => ChangeFolderRequested?.Invoke();
        _useAnyway.Click += (_, _) => UseAnywayRequested?.Invoke();
        _autostart.Click += (_, _) => AutostartChanged?.Invoke(_autostart.Checked);
        _link.Click += (_, _) => Linking = !Linking;
        ResumeLayout(false);
        PerformLayout();
    }

    public event Action? NewCodeRequested;
    public event Action? OpenFolderRequested;
    public event Action? ChangeFolderRequested;
    public event Action? UseAnywayRequested;
    public event Action? AddRequested;
    public event Action<IReadOnlyList<string>>? FilesDropped;
    public event Action<RecentItem>? OpenRequested;
    public event Action<RecentItem>? ShowInFolderRequested;
    public event Action<bool>? AutostartChanged;
    public event Action<string>? UnlinkRequested;
    /// <summary>The QR code is wanted, or not any more.</summary>
    public event Action? LinkingChanged;
    /// <summary>The user resized the window. The size is the one at 100 %.</summary>
    public event Action<Size>? SizeChosen;

    /// <summary>Whether the user is linking one more phone.</summary>
    public bool Linking
    {
        get => _linking;
        set
        {
            if (_linking == value) return;
            _linking = value;
            Display(_model);
            LinkingChanged?.Invoke();
        }
    }

    public bool WantsQr => _linking || _model.Devices.Count == 0;

    /// <summary>For tests, which show the window without taking the user's focus.</summary>
    internal bool Quiet { get; init; }

    /// <summary>Everything in the window, including what needs scrolling to.</summary>
    internal Control Content => _content;

    protected override bool ShowWithoutActivation => Quiet;

    public static Icon AppIcon(Size size)
    {
        using var stream = typeof(MainForm).Assembly.GetManifestResourceStream("app.ico")!;
        return new Icon(stream, size);
    }

    public void Display(WindowModel model)
    {
        _model = model;
        var linked = model.Devices.Count > 0;
        if (!linked) _linking = false;

        SuspendLayout();
        _content.SuspendLayout();
        Theme.Fill(_status, model.Status);
        Theme.Fill(_error, model.Error);
        _useAnyway.Visible = model.OtherFolderPdfs is not null;
        Theme.Fill(_useAnywayNote, model.OtherFolderPdfs is { } pdfs ? UiText.UseAnywayNote(pdfs) : null);
        Theme.Fill(_notice, model.Notice);
        Theme.Fill(_addressNotice, model.AddressChanged ? UiText.AddressChanged : null);

        _qr.Show(model.Qr, firstPhone: !linked);
        _recentTitle.Visible = !WantsQr;
        _recent.Show(model.Recent, model.FolderMissing);
        ShowInBody(WantsQr ? _qr : model.Recent.Count > 0 ? _recent : _noRecent);
        _drop.Show(model.Busy, model.Added, model.CanAdd);

        _phonesTitle.Visible = _phones.Visible = linked;
        _link.Text = _linking ? UiText.BackToFiles : UiText.LinkAnother;
        _phones.Show(model.Devices);

        Theme.Fill(_folder, model.Folder);
        _changeFolder.Enabled = model.CanChangeFolder && model.Busy is null;
        _addressTitle.Visible = _addresses.Visible = model.Addresses.Count > 0;
        _addresses.Show(model.Addresses);
        _autostart.Checked = model.Autostart;
        _autostart.Enabled = model.CanAutostart;
        _content.ResumeLayout(true);
        ResumeLayout(true);
    }

    protected override void OnLoad(EventArgs e)
    {
        base.OnLoad(e);
        // A small or highly scaled screen gets a smaller window that scrolls.
        var room = Screen.FromControl(this).WorkingArea;
        MinimumSize = new Size(Math.Min(MinimumSize.Width, room.Width), Math.Min(MinimumSize.Height, room.Height));
        if (Quiet) return;
        Size = new Size(Math.Min(Width, room.Width), Math.Min(Height, room.Height));
        CenterToScreen();
    }

    protected override void OnResizeEnd(EventArgs e)
    {
        base.OnResizeEnd(e);
        if (WindowState != FormWindowState.Normal) return;
        var size = new Size(ClientSize.Width * 96 / DeviceDpi, ClientSize.Height * 96 / DeviceDpi);
        if (size == _savedSize) return; // It was only moved.
        _savedSize = size;
        SizeChosen?.Invoke(size);
    }

    protected override void OnDragEnter(DragEventArgs e)
    {
        base.OnDragEnter(e);
        // Copy and nothing else: a program that offers only to move its files keeps them.
        var accepted = _model.CanAdd && _model.Busy is null && e.AllowedEffect.HasFlag(DragDropEffects.Copy)
            && e.Data?.GetDataPresent(DataFormats.FileDrop) == true;
        e.Effect = accepted ? DragDropEffects.Copy : DragDropEffects.None;
        _drop.Highlighted = accepted;
    }

    protected override void OnDragLeave(EventArgs e)
    {
        base.OnDragLeave(e);
        _drop.Highlighted = false;
    }

    protected override void OnDragDrop(DragEventArgs e)
    {
        base.OnDragDrop(e);
        _drop.Highlighted = false;
        if (e.Data?.GetData(DataFormats.FileDrop) is string[] { Length: > 0 } files) FilesDropped?.Invoke(files);
    }

    private void Compose()
    {
        var title = Theme.Caption(Theme.Gold, UiText.AppName);
        title.Font = Theme.Font(16F, strong: true);
        title.Margin = Padding.Empty;

        _body.Dock = DockStyle.Fill;
        _body.AutoSize = true;
        _recent.MinimumSize = new Size(0, 150);
        _noRecent.Dock = DockStyle.Fill;
        _noRecent.Padding = new Padding(16, 32, 16, 32);
        _noRecent.BackColor = Theme.Surface;
        foreach (var each in new Control[] { _qr, _recent, _noRecent })
        {
            _body.Controls.Add(each, 0, _body.RowStyles.Count);
            _body.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        }

        var phonesHeading = Theme.Heading(UiText.Devices);
        phonesHeading.Margin = new Padding(0, 4, 0, 4);
        _phonesTitle.Dock = DockStyle.Fill;
        _phonesTitle.Controls.AddRange([phonesHeading, _link]);

        var openFolder = Theme.Button(UiText.OpenFolder);
        openFolder.Click += (_, _) => OpenFolderRequested?.Invoke();
        var folderTitle = Theme.Caption(Theme.Gold, UiText.Folder);
        folderTitle.Anchor = AnchorStyles.Left;
        folderTitle.Font = Theme.Font(10.5F, strong: true);
        var folderRow = Theme.Column(2, wide: 1);
        folderRow.Dock = DockStyle.Fill;
        folderRow.Margin = new Padding(0, 6, 0, 0);
        folderRow.Controls.AddRange([folderTitle, _folder]);
        // A path reads from the left in Arabic too.
        _folder.RightToLeft = RightToLeft.No;
        if (UiText.Arabic) _folder.TextAlign = ContentAlignment.MiddleRight;
        var folderButtons = Row(openFolder, _changeFolder);

        _content.Padding = new Padding(20, 12, 20, 14);
        _content.BackColor = Theme.Background;
        Control[] parts = [title, _status, _error, _useAnyway, _useAnywayNote, _notice, _addressNotice, _recentTitle, _body, _drop, _phonesTitle,
            _phones, folderRow, folderButtons, _addressTitle, _addresses, _autostart];
        // Each in a row of its own number: left to itself, the table gives hidden ones none.
        for (var i = 0; i < parts.Length; i++)
        {
            _content.RowStyles.Add(parts[i] == _body ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.AutoSize));
            _content.Controls.Add(parts[i], 0, i);
        }
        _useAnyway.Anchor = AnchorStyles.Left;
        _useAnyway.Margin = new Padding(0, 6, 0, 2);
        _addressTitle.Margin = new Padding(0, 8, 0, 0);
    }

    // One of the three has all the room.
    private void ShowInBody(Control shown)
    {
        for (var i = 0; i < _body.Controls.Count; i++)
        {
            var visible = _body.Controls[i] == shown;
            _body.Controls[i].Visible = visible;
            _body.RowStyles[i] = visible ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.AutoSize);
        }
    }

    // Buttons side by side that wrap when there is no room.
    private static FlowLayoutPanel Row(params Control[] controls)
    {
        var row = new FlowLayoutPanel
        {
            AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Margin = new Padding(-3, 0, -3, 0),
            Anchor = AnchorStyles.Left | AnchorStyles.Right,
        };
        row.Controls.AddRange(controls);
        return row;
    }
}
