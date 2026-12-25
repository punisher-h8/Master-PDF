using MasterPdfSync.Core;

namespace MasterPdfSync.App;

/// <summary>The linked phones, each with a button to unlink it.</summary>
internal sealed class PhonesPanel : TableLayoutPanel
{
    private string? _shown;

    public PhonesPanel()
    {
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Dock = DockStyle.Fill;
        Margin = Padding.Empty;
        ColumnCount = 2;
        ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
    }

    public event Action<string>? UnlinkRequested;

    public void Show(IReadOnlyList<PairedDevice> devices)
    {
        // Rebuilt only when the list changes, as every request from a phone ends up here.
        var key = string.Join('\n', devices.Select(d => d.DeviceId + d.Name));
        if (key == _shown) return;
        _shown = key;

        SuspendLayout();
        foreach (var old in Controls.Cast<Control>().ToArray()) old.Dispose();
        RowCount = 0;
        foreach (var device in devices)
        {
            var name = Theme.Caption(Theme.Ink, device.Name, ContentAlignment.MiddleLeft);
            var unlink = Theme.Button(UiText.Unlink);
            unlink.AccessibleName = $"{UiText.Unlink}: {device.Name}";
            unlink.Click += (_, _) => UnlinkRequested?.Invoke(device.DeviceId);
            Controls.Add(Theme.Scaled(name));
            Controls.Add(Theme.Scaled(unlink));
        }
        ResumeLayout(true);
    }
}
