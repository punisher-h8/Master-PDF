using QRCoder;

namespace MasterPdfSync.App;

/// <summary>The pairing QR code with what to do with it.</summary>
internal sealed class QrPanel : TableLayoutPanel
{
    private readonly PictureBox _qr = new()
    {
        Size = new Size(270, 270), SizeMode = PictureBoxSizeMode.Zoom, Anchor = AnchorStyles.None,
        BackColor = Color.White, Margin = new Padding(0, 8, 0, 8), Visible = false, AccessibleName = UiText.ScanHint,
    };
    private readonly Label _hint = Theme.Caption(Theme.Ink, UiText.ScanHint, ContentAlignment.TopCenter);
    private readonly Label _reason = Theme.Caption(Theme.Muted, align: ContentAlignment.TopCenter);
    private readonly Label _expiry = Theme.Caption(Theme.Muted, align: ContentAlignment.MiddleCenter);
    private readonly Label _firewall = Theme.Caption(Theme.Muted, UiText.FirewallHint, ContentAlignment.TopCenter);
    private readonly Button _newCode = Theme.Button(UiText.NewCode);
    private string? _payload;

    public QrPanel()
    {
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Dock = DockStyle.Fill;
        Margin = Padding.Empty;
        ColumnCount = 1;
        ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        // Room that is left over goes above and below.
        RowStyles.Add(new RowStyle(SizeType.Percent, 50));
        Controls.Add(new Panel { Size = Size.Empty, Margin = Padding.Empty }, 0, 0);
        Control[] parts = [_hint, _qr, _reason, _expiry, _newCode, _firewall];
        for (var i = 0; i < parts.Length; i++)
        {
            RowStyles.Add(new RowStyle(SizeType.AutoSize));
            Controls.Add(parts[i], 0, i + 1);
        }
        RowStyles.Add(new RowStyle(SizeType.Percent, 50));
        Controls.Add(new Panel { Size = Size.Empty, Margin = Padding.Empty }, 0, parts.Length + 1);
        _newCode.Click += (_, _) => NewCodeRequested?.Invoke();
    }

    public event Action? NewCodeRequested;

    public void Show(QrModel model, bool firstPhone)
    {
        if (model.Payload is { } payload && payload != _payload)
        {
            var old = _qr.Image;
            _qr.Image = QrImage(payload);
            old?.Dispose();
            _payload = payload;
        }
        _qr.Visible = _hint.Visible = _newCode.Visible = model.Payload is not null;
        Theme.Fill(_expiry, model.Payload is null ? null : string.Format(UiText.CodeExpires, UiText.Time(model.ExpiresAt)));
        Theme.Fill(_reason, model.Payload is null ? model.Reason : null);
        _firewall.Visible = firstPhone && model.Payload is not null;
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) _qr.Image?.Dispose();
        base.Dispose(disposing);
    }

    private static Bitmap QrImage(string payload)
    {
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(payload, QRCodeGenerator.ECCLevel.M, forceUtf8: true);
        using var stream = new MemoryStream(new PngByteQRCode(data).GetGraphic(10));
        using var image = Image.FromStream(stream);
        return new Bitmap(image); // A copy that does not need the stream any more.
    }
}
