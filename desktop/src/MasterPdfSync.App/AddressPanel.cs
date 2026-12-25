using Timer = System.Windows.Forms.Timer;

namespace MasterPdfSync.App;

/// <summary>The computer's addresses, to select or copy.</summary>
internal sealed class AddressPanel : FlowLayoutPanel
{
    private readonly Timer _copied = new() { Interval = 2000 };
    private Button? _confirming;
    private string? _shown;

    public AddressPanel()
    {
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Anchor = AnchorStyles.Left | AnchorStyles.Right;
        Margin = Padding.Empty;
        _copied.Tick += (_, _) => EndConfirming();
    }

    public void Show(IReadOnlyList<string> addresses)
    {
        var key = string.Join('\n', addresses);
        if (key == _shown) return;
        _shown = key;
        EndConfirming();
        SuspendLayout();
        foreach (var old in Controls.Cast<Control>().ToArray()) old.Dispose();
        foreach (var address in addresses) Controls.Add(One(address));
        ResumeLayout(true);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) _copied.Dispose();
        base.Dispose(disposing);
    }

    // Kept together when the row wraps.
    private FlowLayoutPanel One(string address)
    {
        var font = Theme.Font(11F, strong: true);
        var text = new TextBox
        {
            Text = address, ReadOnly = true, BorderStyle = BorderStyle.None, BackColor = Theme.Background,
            ForeColor = Theme.Ink, Font = font, Anchor = AnchorStyles.None, RightToLeft = RightToLeft.No,
            TextAlign = UiText.Arabic ? HorizontalAlignment.Right : HorizontalAlignment.Left,
            Margin = new Padding(0, 3, 4, 3),
            AccessibleName = UiText.Address,
        };
        text.Disposed += (_, _) => font.Dispose();
        var copy = Theme.Button(UiText.Copy);
        copy.AccessibleName = $"{UiText.Copy} {address}";
        copy.Click += (_, _) => Copy(address, copy);
        var pair = new FlowLayoutPanel
        {
            AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, WrapContents = false,
            Margin = new Padding(0, 0, 16, 0),
        };
        pair.Controls.AddRange([text, copy]);
        Theme.Scaled(pair);
        text.Width = TextRenderer.MeasureText(address, font).Width;
        return pair;
    }

    private void Copy(string address, Button button)
    {
        try
        {
            Clipboard.SetText(address);
        }
        catch (System.Runtime.InteropServices.ExternalException)
        {
            return; // Another program holds the clipboard. The button does not say that it worked.
        }
        EndConfirming();
        _confirming = button;
        button.Text = UiText.Copied;
        _copied.Start();
    }

    private void EndConfirming()
    {
        _copied.Stop();
        if (_confirming is { IsDisposed: false } button) button.Text = UiText.Copy;
        _confirming = null;
    }
}
